// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
package com.explorerdesktop.functions;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.azure.core.http.rest.PagedIterable;
import com.azure.storage.blob.BlobClient;
import com.azure.storage.blob.BlobContainerClient;
import com.azure.storage.blob.models.BlobImmutabilityPolicy;
import com.azure.storage.blob.models.BlobImmutabilityPolicyMode;
import com.azure.storage.blob.models.BlobItem;
import com.azure.storage.blob.models.BlobProperties;
import com.azure.storage.blob.models.ListBlobsOptions;
import com.explorerdesktop.engine.store.ResultStore;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import org.junit.jupiter.api.Test;

/** The storage emulator cannot lock files or keep versions, so these check what is asked of Azure. */
class ResultLockTest {

    private static final Instant UNTIL = Instant.parse("2037-01-01T10:00:00.123Z");
    private static final OffsetDateTime END = OffsetDateTime.parse("2037-01-01T10:00:00Z");
    private final BlobContainerClient container = mock();

    private void holds(BlobItem... items) {
        PagedIterable<BlobItem> found = mock();
        when(found.iterator()).thenReturn(List.of(items).iterator());
        when(container.listBlobs(argThat((ListBlobsOptions o) -> "runs/r/".equals(o.getPrefix())), any())).thenReturn(found);
    }

    private BlobClient file(String name, OffsetDateTime lockedUntil) {
        BlobClient file = mock();
        BlobProperties properties = mock();
        when(properties.getImmutabilityPolicy()).thenReturn(lockedUntil == null ? null : new BlobImmutabilityPolicy().setExpiryTime(lockedUntil));
        when(file.getProperties()).thenReturn(properties);
        when(container.getBlobClient(name)).thenReturn(file);
        return file;
    }

    @Test
    void locksEachFileOnce() {
        BlobClient open = file("runs/r/a/1/part", null);
        BlobClient done = file("runs/r/a/1/manifest.json", END);
        holds(new BlobItem().setName("runs/r/a/1/part"), new BlobItem().setName("runs/r/a/1/manifest.json"));
        new ResultStore(container).lock("runs/r/", UNTIL, BlobImmutabilityPolicyMode.LOCKED);
        verify(open).setImmutabilityPolicy(argThat(p -> END.equals(p.getExpiryTime()) && p.getPolicyMode() == BlobImmutabilityPolicyMode.LOCKED));
        verify(done, never()).setImmutabilityPolicy(any());
    }

    @Test
    void deletesOldVersionsTooButNotWhatIsStillNeeded() {
        BlobClient file = file("runs/r/a/1/part", null);
        BlobClient version = mock();
        when(file.getVersionClient("v1")).thenReturn(version);
        BlobClient needed = file("runs/r/b/2/part", null);
        holds(new BlobItem().setName("runs/r/a/1/part").setVersionId("v1"), new BlobItem().setName("runs/r/b/2/part").setVersionId("v2"));
        new ResultStore(container).delete("runs/r/", List.of("runs/r/b/2"));
        verify(file).deleteIfExists();
        verify(version).deleteIfExists();
        assertThat(org.mockito.Mockito.mockingDetails(needed).getInvocations()).isEmpty();
    }
}
