package com.ssau.chat.repository;

import com.ssau.chat.entity.UserEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;
import java.util.Set;

@Repository
public interface UserRepository extends JpaRepository<UserEntity, Long>{
    @Query(value = "SELECT * FROM app_user WHERE username = :name AND issuer IS NULL AND state = 'ACTIVE'", nativeQuery = true)
    Optional<UserEntity> findByUsername(@Param("name") String username);
    @Query(value = "SELECT * FROM app_user WHERE id = :id AND state = 'ACTIVE'", nativeQuery = true)
    Optional<UserEntity> findActive(@Param("id") Long id);

    @Query(value = "SELECT * FROM app_user WHERE state = 'ACTIVE'", nativeQuery = true)
    List<UserEntity> findActiveUsers();

    @Query(value = "SELECT * FROM app_user WHERE id = :id AND issuer IS NULL AND state = 'ACTIVE' FOR NO KEY UPDATE", nativeQuery = true)
    Optional<UserEntity> lockLocal(@Param("id") Long id);

    @Query("SELECT u FROM UserEntity u WHERE u.id IN :userIds")
    List<UserEntity> findUsernamesByIds(@Param("userIds") Set<Long> userIds);

    @Query(value = "SELECT * FROM app_user WHERE state = 'ACTIVE' AND username ILIKE %:query% LIMIT 10", nativeQuery = true)
    List<UserEntity> searchByUsername(@Param("query") String query);

    @Query(value = "SELECT EXISTS(SELECT FROM app_user WHERE issuer IS NULL AND username = :name AND state = 'ACTIVE')", nativeQuery = true)
    boolean existsByUsername(@Param("name") String username);
    @Query(value = "SELECT EXISTS(SELECT FROM app_user WHERE issuer IS NULL AND email = :email AND state = 'ACTIVE')", nativeQuery = true)
    boolean existsByEmail(@Param("email") String email);

}
