package com.rsdp.service.ai;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.rsdp.entity.AsyncTask;
import com.rsdp.mapper.AsyncTaskMapper;
import com.rsdp.service.ai.VectorBackfillService.BackfillResult;
import com.rsdp.service.ai.VectorBackfillService.BatchResult;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class VectorRebuildServiceTest {

    private final AsyncTaskMapper mapper = mock(AsyncTaskMapper.class);
    private final VectorBackfillService backfill = mock(VectorBackfillService.class);
    private final ObjectMapper json = new ObjectMapper();
    private final VectorRebuildService service = new VectorRebuildService(mapper, backfill, json);

    @BeforeEach
    void prepareTask() {
        var task = new AsyncTask();
        task.setTaskType("vector_rebuild");
        task.setInputData("{\"batchSize\":1}");
        when(mapper.selectById("TASK-A")).thenReturn(task);
    }

    @Test
    void movesPastAFailedPageAndFinishesWithVisibleFailureCounts() throws Exception {
        when(mapper.claimPendingTask("TASK-A")).thenReturn(1);
        when(mapper.update(any(AsyncTask.class), any())).thenReturn(1);
        when(backfill.indexBatch(null, 1)).thenReturn(new BatchResult("IMG-BROKEN", new BackfillResult(0, 1)));
        when(backfill.indexBatch("IMG-BROKEN", 1)).thenReturn(new BatchResult(null, new BackfillResult(1, 0)));

        service.executeRebuildTask("TASK-A");

        var updates = ArgumentCaptor.forClass(AsyncTask.class);
        verify(mapper, times(3)).update(updates.capture(), any());
        var completed = updates.getAllValues().getLast();
        assertThat(completed.getStatus()).isEqualTo("partial_success");
        assertThat(completed.getCompletedAt()).isNotNull();
        assertThat(json.readTree(completed.getResultData()).path("totalSuccess").asInt()).isEqualTo(1);
        assertThat(json.readTree(completed.getResultData()).path("totalFailed").asInt()).isEqualTo(1);
    }

    @Test
    void aTaskThatWasAlreadyClaimedDoesNotRunAgain() {
        when(mapper.claimPendingTask("TASK-A")).thenReturn(0);

        service.executeRebuildTask("TASK-A");

        verifyNoInteractions(backfill);
    }
}
