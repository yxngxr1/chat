package com.ssau.chat.repository;

import com.ssau.chat.entity.enums.Role;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.security.authentication.InsufficientAuthenticationException;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Collection;
import java.util.HashSet;
import java.util.Map;
import java.util.Optional;

@Repository
@RequiredArgsConstructor
public class ProfileRepository {
    private final JdbcTemplate db;
    private final NamedParameterJdbcTemplate named;

    public record Identity(String issuer, String subject, long issuedAt, String username, String email) {}

    @Transactional
    public long resolve(Identity identity, Instant now) {
        var match = find(identity);
        if (match.isEmpty()) {
            db.update("""
                    INSERT INTO app_user(issuer,subject,profile_iat,username,email,created_at)
                    VALUES (?,?,?,?,?,?) ON CONFLICT (issuer,subject) DO NOTHING
                    """, identity.issuer(), identity.subject(), identity.issuedAt(), identity.username(),
                    identity.email(), now.atOffset(ZoneOffset.UTC));
            // A separate READ COMMITTED statement sees a concurrent insertion after ON CONFLICT.
            match = find(identity);
        }
        var profile = match.filter(Profile::active).orElseThrow(ProfileRepository::inactive);
        if (profile.issuedAt() < identity.issuedAt()) {
            db.update("""
                    UPDATE app_user SET username=?,email=?,profile_iat=?
                    WHERE id=? AND state='ACTIVE' AND profile_iat < ?
                    """, identity.username(), identity.email(), identity.issuedAt(), profile.id(), identity.issuedAt());
            if (!active(profile.id())) throw inactive();
        }
        return profile.id();
    }

    private record Profile(long id, long issuedAt, boolean active) {}

    private Optional<Profile> find(Identity identity) {
        return db.query("""
                SELECT id,profile_iat,state='ACTIVE' FROM app_user WHERE issuer=? AND subject=?
                """, (rs, row) -> new Profile(rs.getLong(1), rs.getLong(2), rs.getBoolean(3)),
                identity.issuer(), identity.subject()).stream().findFirst();
    }

    public boolean active(long id) {
        return Boolean.TRUE.equals(db.queryForObject(
                "SELECT EXISTS(SELECT FROM app_user WHERE id=? AND state='ACTIVE')", Boolean.class, id));
    }

    public Role localRole(long id) {
        return db.query("SELECT role FROM app_user WHERE id=? AND state='ACTIVE' AND issuer IS NULL",
                (rs, row) -> Role.valueOf(rs.getString(1)), id).stream().findFirst()
                .orElseThrow(ProfileRepository::inactive);
    }

    // Always lock the entire set in the same order, before changing membership.
    public boolean lockActive(long actorId, Collection<Long> members) {
        var required = new HashSet<>(members);
        required.add(actorId);
        var ids = named.queryForList("""
                SELECT id FROM app_user WHERE state='ACTIVE' AND id IN (:ids) ORDER BY id FOR SHARE
                """, Map.of("ids", required), Long.class);
        if (!ids.contains(actorId)) throw inactive();
        return ids.size() == required.size();
    }

    public static InsufficientAuthenticationException inactive() {
        return new InsufficientAuthenticationException("Inactive account");
    }
}
