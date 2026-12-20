package main

import (
	"context"
	"errors"
	"log"
	"net"
	"net/http"
	"os"
	"os/signal"
	"syscall"
	"time"

	"github.com/redis/go-redis/v9"
)

func required(key string) string {
	value := os.Getenv(key)
	if value == "" {
		log.Fatalf("missing %s", key)
	}
	return value
}

func main() {
	ctx, stop := signal.NotifyContext(context.Background(), os.Interrupt, syscall.SIGTERM)
	defer stop()
	keysURL := required("JWKS_URL")
	d := delivery{
		auth: &verifier{issuer: required("ISSUER")},
		redis: redis.NewClient(&redis.Options{
			Addr: required("REDIS_ADDR"), Password: required("REDIS_PASSWORD"),
			Protocol: 2, DialTimeout: 2 * time.Second, MaxRetries: -1, ContextTimeoutEnabled: true,
		}),
		env: required("CHANNEL_ENV"), origin: required("EVENTS_ORIGIN"),
	}
	defer d.redis.Close()
	go func() {
		for ctx.Err() == nil {
			wait := time.Minute
			if !d.auth.refresh(ctx, keysURL) {
				wait = 5 * time.Second
			}
			select {
			case <-ctx.Done():
				return
			case <-time.After(wait):
			}
		}
	}()
	mux := http.NewServeMux()
	mux.HandleFunc("GET /ws/events", d.events)
	mux.HandleFunc("GET /live", func(w http.ResponseWriter, r *http.Request) { w.WriteHeader(http.StatusOK) })
	mux.HandleFunc("GET /ready", func(w http.ResponseWriter, r *http.Request) {
		check, cancel := context.WithTimeout(r.Context(), time.Second)
		defer cancel()
		if ctx.Err() != nil || d.auth.current() == nil || d.redis.Ping(check).Err() != nil {
			w.WriteHeader(http.StatusServiceUnavailable)
			return
		}
		w.WriteHeader(http.StatusOK)
	})
	server := &http.Server{
		Addr: ":8080", Handler: mux, ReadHeaderTimeout: 5 * time.Second,
		BaseContext: func(net.Listener) context.Context { return ctx },
	}
	go func() { <-ctx.Done(); _ = server.Close() }()
	if err := server.ListenAndServe(); !errors.Is(err, http.ErrServerClosed) {
		log.Fatal(err)
	}
}
