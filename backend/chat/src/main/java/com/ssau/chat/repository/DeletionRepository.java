package com.ssau.chat.repository;

import jakarta.persistence.EntityNotFoundException;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.util.Optional;

@Repository
@RequiredArgsConstructor
public class DeletionRepository {
    private final JdbcTemplate db;

    public record Target(long id, String issuer, String subject) {}
    private record Account(Target target, String state, String role) {}

    @Transactional
    public Optional<Target> begin(long actor, boolean admin, long id) {
        var rows = db.query("""
                SELECT id,issuer,subject,state,role FROM app_user
                WHERE id IN (?,?) ORDER BY id FOR NO KEY UPDATE
                """, (rs, n) -> new Account(new Target(rs.getLong(1), rs.getString(2), rs.getString(3)),
                rs.getString(4), rs.getString(5)), actor, id);
        var caller = rows.stream().filter(row -> row.target.id == actor && row.state.equals("ACTIVE"))
                .findFirst().orElseThrow(ProfileRepository::inactive);
        if (actor != id && (!admin || (caller.target.issuer == null && !"ROLE_ADMIN".equals(caller.role)))) {
            throw new AccessDeniedException("Administrator required");
        }
        var account = rows.stream().filter(row -> row.target.id == id).findFirst()
                .orElseThrow(EntityNotFoundException::new);
        if (account.state.equals("DELETED")) return Optional.empty();
        if (account.state.equals("ACTIVE")) {
            db.update("DELETE FROM chat_user WHERE user_id=?", id);
            db.update("""
                    UPDATE app_user SET username=NULL,email=NULL,password=NULL,role=NULL,
                        state=CASE WHEN issuer IS NULL THEN 'DELETED' ELSE 'DELETE_PENDING' END,
                        retry_at=CASE WHEN issuer IS NOT NULL THEN now() END WHERE id=?
                    """, id);
        }
        return account.target.issuer == null ? Optional.empty() : Optional.of(account.target);
    }

    // One short lease per attempt. Never hold a database lock during an HTTP request.
    @Transactional
    public Optional<Target> claim(Long id) {
        return db.query("""
                UPDATE app_user SET delete_attempts=delete_attempts+1,
                    retry_at=now()+ interval '30 seconds' * (1 << least(delete_attempts,6))
                WHERE id=(SELECT id FROM app_user WHERE state='DELETE_PENDING' AND retry_at<=now()
                    AND (CAST(? AS bigint) IS NULL OR id=?) ORDER BY retry_at,id LIMIT 1 FOR UPDATE SKIP LOCKED)
                RETURNING id,issuer,subject
                """, (rs, row) -> new Target(rs.getLong(1), rs.getString(2), rs.getString(3)), id, id)
                .stream().findFirst();
    }

    @Transactional
    public void complete(long id) {
        db.update("UPDATE app_user SET state='DELETED',retry_at=NULL WHERE id=? AND state='DELETE_PENDING'", id);
    }

    public boolean completed(long id) {
        return Boolean.TRUE.equals(db.queryForObject("SELECT state='DELETED' FROM app_user WHERE id=?", Boolean.class, id));
    }
}
