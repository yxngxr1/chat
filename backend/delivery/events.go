package main

import (
	"context"
	"encoding/json/v2"
	"net/http"
	"regexp"
	"time"

	"github.com/coder/websocket"
	"github.com/redis/go-redis/v9"
)

type delivery struct {
	auth        *verifier
	redis       *redis.Client
	env, origin string
}

type credentials struct {
	Type     string `json:"type"`
	Protocol int    `json:"protocol"`
	Token    string `json:"token"`
}

var eventID = regexp.MustCompile("(?i)^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$")

// Redis carries notifications only. Reject control frames, text and extra fields.
func validEvent(data []byte) bool {
	var event struct {
		Type     string `json:"type"`
		ID       string `json:"eventId"`
		Chat     int64  `json:"chatId"`
		Message  int64  `json:"messageId"`
		Version  int64  `json:"version"`
		Position int64  `json:"position"`
		Read     int64  `json:"readPosition"`
	}
	if len(data) > 1024 || json.Unmarshal(data, &event, json.RejectUnknownMembers(true)) != nil ||
		!eventID.MatchString(event.ID) || event.Chat < 1 {
		return false
	}
	var fields map[string]any
	if json.Unmarshal(data, &fields) != nil {
		return false
	}
	switch event.Type {
	case "message.created", "message.updated", "message.deleted":
		return len(fields) == 6 && event.Message > 0 && event.Position > 0 && event.Version > 0
	case "read":
		return len(fields) == 4 && event.Read > 0
	case "delivered":
		return len(fields) == 4 && event.Message > 0
	}
	return false
}

func send(ctx context.Context, ws *websocket.Conn, data []byte) error {
	ctx, cancel := context.WithTimeout(ctx, 2*time.Second)
	defer cancel()
	return ws.Write(ctx, websocket.MessageText, data)
}

func reject(ctx context.Context, ws *websocket.Conn, code string) {
	_ = send(ctx, ws, []byte(`{"type":"error","code":"`+code+`"}`))
	_ = ws.Close(websocket.StatusPolicyViolation, code)
}

func authenticate(ctx context.Context, ws *websocket.Conn, auth *verifier) (string, time.Time) {
	// A Read deadline would close the socket before we can report auth_timeout.
	first := make(chan credentials, 1)
	go func() {
		kind, data, err := ws.Read(ctx)
		var frame credentials
		if err != nil || kind != websocket.MessageText || json.Unmarshal(data, &frame, json.RejectUnknownMembers(true)) != nil {
			frame = credentials{}
		}
		first <- frame
	}()
	select {
	case <-ctx.Done():
	case <-time.After(5 * time.Second):
		reject(ctx, ws, "auth_timeout")
	case frame := <-first:
		if frame.Type == "auth" && frame.Token != "" && frame.Protocol != 0 {
			if frame.Protocol != 1 {
				reject(ctx, ws, "unsupported_version")
				break
			}
			if sub, exp := auth.verify(frame.Token); sub != "" {
				return sub, exp
			}
		}
		reject(ctx, ws, "unauthorized")
	}
	return "", time.Time{}
}

func (d *delivery) events(w http.ResponseWriter, r *http.Request) {
	if r.URL.EscapedPath() != "/ws/events" || r.URL.RawQuery != "" || r.URL.ForceQuery ||
		len(r.Header.Values("Origin")) != 1 || r.Header.Get("Origin") != d.origin {
		http.NotFound(w, r)
		return
	}
	ws, err := websocket.Accept(w, r, &websocket.AcceptOptions{OriginPatterns: []string{d.origin}})
	if err != nil {
		return
	}
	defer ws.CloseNow()
	ws.SetReadLimit(16 << 10)
	sub, exp := authenticate(r.Context(), ws, d.auth)
	if sub == "" {
		return
	}

	// Each connection owns its subscription. CloseRead also rejects a second command.
	socket := ws.CloseRead(r.Context())
	ctx, cancel := context.WithDeadline(socket, exp)
	defer cancel()
	channel := userChannel(d.env, d.auth.issuer, sub)
	stream := d.redis.Subscribe(ctx, channel)
	defer stream.Close()
	stop := context.AfterFunc(ctx, func() { _ = stream.Close() })
	defer stop()

	reply, err := stream.ReceiveTimeout(ctx, 5*time.Second)
	ack, ok := reply.(*redis.Subscription)
	if err == nil && ok && ack.Kind == "subscribe" && ack.Channel == channel && time.Now().Before(exp) {
		err = send(ctx, ws, []byte(`{"type":"ready","protocol":1}`))
		for err == nil && ctx.Err() == nil {
			var msg *redis.Message
			msg, err = stream.ReceiveMessage(ctx)
			if err == nil && msg.Channel == channel && validEvent([]byte(msg.Payload)) && time.Now().Before(exp) {
				err = send(ctx, ws, []byte(msg.Payload))
			}
		}
	}
	if socket.Err() != nil {
		return
	}
	if !time.Now().Before(exp) {
		reject(socket, ws, "token_expired")
		return
	}
	// Redis Pub/Sub cannot replay messages missed during a disconnect.
	_ = ws.Close(websocket.StatusTryAgainLater, "reconnect")
}
