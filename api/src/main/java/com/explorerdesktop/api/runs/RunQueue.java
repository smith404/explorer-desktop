// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
package com.explorerdesktop.api.runs;

import com.azure.storage.queue.QueueClient;
import com.azure.storage.queue.QueueServiceClient;
import java.util.UUID;
import org.springframework.stereotype.Component;

/** Hands runs to the background workers. */
@Component
public class RunQueue {

    private final QueueClient requests;
    private final QueueClient cancellations;

    public RunQueue(QueueServiceClient queues) {
        this.requests = queues.getQueueClient("run-requests");
        this.cancellations = queues.getQueueClient("run-cancellations");
    }

    public void send(UUID runId) {
        requests.sendMessage(runId.toString());
    }

    /** Lets the workers know at once. If this is lost, they notice it later by themselves. */
    public void cancel(UUID runId) {
        cancellations.sendMessage(runId.toString());
    }
}
