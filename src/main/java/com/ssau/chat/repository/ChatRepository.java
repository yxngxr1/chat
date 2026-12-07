package com.ssau.chat.repository;

import com.ssau.chat.entity.ChatEntity;
import jakarta.persistence.LockModeType;
import jakarta.transaction.Transactional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

import java.util.Optional;

public interface ChatRepository extends JpaRepository<ChatEntity, Long> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select c from ChatEntity c where c.id = :chatId")
    Optional<ChatEntity> findForUpdate(Long chatId);

    @Transactional
    @Modifying
    @Query("DELETE FROM ChatEntity c WHERE c.id = :chatId")
    void deleteById(Long chatId);

}
