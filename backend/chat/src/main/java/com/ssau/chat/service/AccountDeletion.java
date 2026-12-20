package com.ssau.chat.service;

import com.ssau.chat.repository.DeletionRepository;
import com.ssau.chat.repository.DeletionRepository.Target;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
@Slf4j
public class AccountDeletion {
    public interface Directory {
        void remove(Target target);
    }

    private final DeletionRepository deletions;
    private final ObjectProvider<Directory> directory;

    public void delete(long actor, boolean admin, long id) {
        if (deletions.begin(actor, admin, id).isEmpty()) return;
        if (deletions.claim(id).map(this::attempt).orElseGet(() -> deletions.completed(id))) return;
        throw new IllegalStateException("Deletion pending");
    }

    @Scheduled(fixedDelayString = "${chat.delete-interval-ms:10000}")
    public void retry() {
        if (directory.getIfAvailable() == null) return;
        for (int i = 0; i < 10; i++) {
            var next = deletions.claim(null);
            if (next.isEmpty()) return;
            attempt(next.get());
        }
    }

    private boolean attempt(Target target) {
        try {
            directory.getObject().remove(target);
            deletions.complete(target.id());
            return true;
        } catch (RuntimeException error) {
            log.warn("Account deletion pending: {}", error.getClass().getSimpleName());
            return false;
        }
    }
}
