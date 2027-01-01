package com.zenobase.jobs;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.util.function.Function;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.opensearch.client.opensearch.OpenSearchClient;
import org.opensearch.client.opensearch.snapshot.CreateSnapshotResponse;
import org.opensearch.client.opensearch.snapshot.OpenSearchSnapshotClient;

public class SnapshotManagerStateTest {

	private final OpenSearchClient client = mock(OpenSearchClient.class);
	private final OpenSearchSnapshotClient snapshots = mock(OpenSearchSnapshotClient.class);

	@ParameterizedTest
	@ValueSource(strings = { "PARTIAL", "FAILED" })
	public void testIncompleteSnapshotFails(String state) throws IOException {
		when(client.snapshot()).thenReturn(snapshots);
		when(snapshots.create(any(Function.class))).thenReturn(
			CreateSnapshotResponse.of(r -> r.snapshot(s -> s.snapshot("1").state(state)))
		);

		assertThatThrownBy(() -> new SnapshotManager(client, "repository").snapshot())
			.isInstanceOf(IllegalStateException.class)
			.hasMessageContaining(state);
	}
}
