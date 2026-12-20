package main

import (
	"context"
	"crypto/sha256"
	"fmt"
	"slices"
	"strings"
	"sync/atomic"
	"time"

	"github.com/lestrrat-go/jwx/v3/jwa"
	"github.com/lestrrat-go/jwx/v3/jwk"
	"github.com/lestrrat-go/jwx/v3/jwt"
)

type signingKeys struct {
	set        jwk.Set
	validUntil time.Time
}

type verifier struct {
	issuer string
	keys   atomic.Pointer[signingKeys]
}

// Only the configured realm supplies keys. Untrusted tokens never trigger HTTP requests.
func (v *verifier) refresh(ctx context.Context, endpoint string) bool {
	ctx, cancel := context.WithTimeout(ctx, 3*time.Second)
	defer cancel()
	keys, err := jwk.Fetch(ctx, endpoint)
	if err != nil {
		return false
	}
	trusted := jwk.NewSet()
	for i := 0; i < keys.Len(); i++ {
		key, _ := keys.Key(i)
		id, _ := key.KeyID()
		use, _ := key.KeyUsage()
		alg, _ := key.Algorithm()
		if id == "" || use != "sig" || key.KeyType() != jwa.RSA() || alg != jwa.RS256() {
			continue
		}
		if _, duplicate := trusted.LookupKeyID(id); duplicate || trusted.AddKey(key) != nil {
			return false
		}
	}
	if trusted.Len() == 0 {
		return false
	}
	v.keys.Store(&signingKeys{trusted, time.Now().Add(5 * time.Minute)})
	return true
}

func (v *verifier) current() jwk.Set {
	if keys := v.keys.Load(); keys != nil && time.Now().Before(keys.validUntil) {
		return keys.set
	}
	return nil
}

func (v *verifier) verify(raw string) (string, time.Time) {
	keys := v.current()
	if keys == nil {
		return "", time.Time{}
	}
	token, err := jwt.ParseString(raw, jwt.WithKeySet(keys), jwt.WithIssuer(v.issuer),
		jwt.WithAudience("delivery-api"), jwt.WithClaimValue("azp", "chat-web"),
		jwt.WithClaimValue("typ", "Bearer"), jwt.WithRequiredClaim("iat"), jwt.WithRequiredClaim("exp"))
	if err != nil {
		return "", time.Time{}
	}
	sub, _ := token.Subject()
	expires, _ := token.Expiration()
	issued, _ := token.IssuedAt()
	var sid string
	var realm map[string]any
	if strings.TrimSpace(sub) == "" || len(sub) > 255 || strings.ContainsRune(sub, 0) ||
		token.Get("sid", &sid) != nil || strings.TrimSpace(sid) == "" || !issued.Before(expires) ||
		!time.Now().Before(expires) || token.Get("realm_access", &realm) != nil {
		return "", time.Time{}
	}
	roles, _ := realm["roles"].([]any)
	if !slices.Contains(roles, "chat-user") {
		return "", time.Time{}
	}
	return sub, expires
}

func userChannel(env, issuer, subject string) string {
	return fmt.Sprintf("chat:%s:v1:user:%x", env, sha256.Sum256([]byte(issuer+"\x00"+subject)))
}
