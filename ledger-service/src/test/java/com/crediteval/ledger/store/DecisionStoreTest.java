package com.crediteval.ledger.store;

import com.crediteval.ledger.consumer.PoisonMessageException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class DecisionStoreTest {

    @Mock
    DecisionRepository repo;

    @InjectMocks
    DecisionStore store;

    private static final String VALID =
            "{\"decision\":{\"decisionId\":\"d-1\",\"applicationId\":\"app-1\",\"decision\":\"APPROVE\"}}";

    @Test
    void persists_a_new_decision_once() {
        when(repo.existsByDecisionId("d-1")).thenReturn(false);

        store.append(VALID);

        ArgumentCaptor<DecisionEntity> saved = ArgumentCaptor.forClass(DecisionEntity.class);
        verify(repo).save(saved.capture());
        DecisionEntity e = saved.getValue();
        assertThat(e.getDecisionId()).isEqualTo("d-1");
        assertThat(e.getApplicationId()).isEqualTo("app-1");
        assertThat(e.getId()).isNotNull();
        assertThat(e.getPartitionDate()).isNotNull();
        assertThat(e.getPayload()).isEqualTo(VALID);
    }

    @Test
    void is_idempotent_skips_a_duplicate_decisionId() {
        when(repo.existsByDecisionId("d-1")).thenReturn(true);

        store.append(VALID);

        verify(repo, never()).save(any());
    }

    @Test
    void malformed_json_is_poison_not_retryable() {
        assertThatThrownBy(() -> store.append("{not valid json"))
                .isInstanceOf(PoisonMessageException.class);
        verify(repo, never()).save(any());
    }

    @Test
    void missing_decisionId_is_poison_not_retryable() {
        assertThatThrownBy(() -> store.append("{\"decision\":{\"applicationId\":\"app-1\"}}"))
                .isInstanceOf(PoisonMessageException.class);
        verify(repo, never()).save(any());
    }

    @Test
    void findTrace_returns_stored_payload() {
        DecisionEntity e = new DecisionEntity();
        e.setPayload(VALID);
        when(repo.findByDecisionId("d-1")).thenReturn(Optional.of(e));

        assertThat(store.findTrace("d-1")).contains(VALID);
    }
}
