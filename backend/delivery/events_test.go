package main

import (
	"context"
	"crypto/rand"
	"crypto/rsa"
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"os"
	"strings"
	"testing"
	"time"

	"github.com/coder/websocket"
	"github.com/lestrrat-go/jwx/v3/jwa"
	"github.com/lestrrat-go/jwx/v3/jwk"
	"github.com/lestrrat-go/jwx/v3/jwt"
	"github.com/redis/go-redis/v9"
)

func check(t *testing.T, err error) {
	t.Helper()
	if err != nil {
		t.Fatal(err)
	}
}

func example(t *testing.T, file string, dest any) {
	data, err := os.ReadFile("../contracts/examples/" + file + ".json")
	check(t, err)
	check(t, json.Unmarshal(data, dest))
}

func TestContract(t *testing.T) {
	var key struct{ Environment, Issuer, Subject, Channel string }
	example(t, "redis", &key)
	if userChannel(key.Environment, key.Issuer, key.Subject) != key.Channel {
		t.Fatal("unexpected user channel")
	}
	var good map[string][]json.RawMessage
	var bad struct{ Events map[string][]json.RawMessage }
	example(t, "events", &good)
	example(t, "invalid", &bad)
	for kind, events := range good {
		for _, event := range events {
			if validEvent(event) != (kind == "messageChanged" || kind == "read" || kind == "delivered") {
				t.Fatalf("unexpected Redis policy for %s", kind)
			}
		}
	}
	for _, event := range bad.Events["messageChanged"] {
		if validEvent(event) {
			t.Fatal("invalid notification accepted")
		}
	}
}

func TestDelivery(t *testing.T) {
	addr := os.Getenv("TEST_REDIS_ADDR")
	if addr == "" {
		t.Skip("set TEST_REDIS_ADDR for the Redis integration test")
	}
	ctx, cancel := context.WithTimeout(t.Context(), 20*time.Second)
	defer cancel()
	const origin = "https://chat.localhost:8443"
	const issuer = "https://auth.example/realm"
	raw, err := rsa.GenerateKey(rand.Reader, 2048)
	check(t, err)
	key, err := jwk.Import(raw)
	check(t, err)
	check(t, key.Set("kid", "local"))
	check(t, key.Set("alg", jwa.RS256()))
	check(t, key.Set("use", "sig"))
	public, err := jwk.PublicKeyOf(key)
	check(t, err)
	jwks := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, _ *http.Request) {
		_ = json.NewEncoder(w).Encode(map[string]any{"keys": []jwk.Key{public}})
	}))
	defer jwks.Close()
	start := func() string {
		client := redis.NewClient(&redis.Options{Addr: addr, Protocol: 2})
		t.Cleanup(func() { client.Close() })
		d := delivery{auth: &verifier{issuer: issuer}, redis: client, env: "test", origin: origin}
		if !d.auth.refresh(ctx, jwks.URL) {
			t.Fatal("JWKS unavailable")
		}
		server := httptest.NewServer(http.HandlerFunc(d.events))
		t.Cleanup(server.Close)
		return "ws" + strings.TrimPrefix(server.URL, "http") + "/ws/events"
	}
	open := func(url, user, audience, want string, ttl time.Duration) *websocket.Conn {
		t.Helper()
		token, err := jwt.NewBuilder().Issuer(issuer).Subject(user).Audience([]string{audience}).
			IssuedAt(time.Now().Add(-time.Second)).Expiration(time.Now().Add(ttl)).
			Claim("sid", "session").Claim("typ", "Bearer").Claim("azp", "chat-web").
			Claim("realm_access", map[string]any{"roles": []string{"chat-user"}}).Build()
		check(t, err)
		signed, err := jwt.Sign(token, jwt.WithKey(jwa.RS256(), key))
		check(t, err)
		ws, _, err := websocket.Dial(ctx, url, &websocket.DialOptions{HTTPHeader: http.Header{"Origin": {origin}}})
		check(t, err)
		t.Cleanup(func() { ws.CloseNow() })
		check(t, send(ctx, ws, []byte(`{"type":"auth","protocol":1,"token":"`+string(signed)+`"}`)))
		expect(t, ctx, ws, want)
		return ws
	}
	first, second := start(), start()
	const ready = `{"type":"ready","protocol":1}`
	open(first, "a", "chat-api", `{"type":"error","code":"unauthorized"}`, time.Minute)
	a1 := open(first, "a", "delivery-api", ready, time.Minute)
	a2 := open(second, "a", "delivery-api", ready, time.Minute)
	b := open(second, "b", "delivery-api", ready, time.Minute)
	publisher := redis.NewClient(&redis.Options{Addr: addr})
	defer publisher.Close()
	publish := func(user, frame string) {
		check(t, publisher.Publish(ctx, userChannel("test", issuer, user), frame).Err())
	}
	const msg = `{"type":"message.created","eventId":"00000000-0000-4000-8000-000000000121","chatId":7,"messageId":42,"position":121,"version":1}`
	const read = `{"type":"read","eventId":"00000000-0000-4000-8000-000000000202","chatId":7,"readPosition":121}`
	publish("a", msg)
	publish("b", read)
	expect(t, ctx, a1, msg)
	expect(t, ctx, a2, msg)
	expect(t, ctx, b, read)
	check(t, a1.Close(websocket.StatusNormalClosure, ""))
	publish("a", msg)
	expect(t, ctx, a2, msg)
	idle := open(first, "idle", "delivery-api", ready, 2*time.Second)
	expect(t, ctx, idle, `{"type":"error","code":"token_expired"}`)
}

func expect(t *testing.T, ctx context.Context, ws *websocket.Conn, want string) {
	t.Helper()
	_, data, err := ws.Read(ctx)
	check(t, err)
	if string(data) != want {
		t.Fatalf("unexpected frame, expected %s", want)
	}
}
