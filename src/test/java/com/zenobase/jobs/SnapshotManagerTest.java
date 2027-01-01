package com.zenobase.jobs;

import static org.assertj.core.api.Assertions.assertThat;

import com.zenobase.common.PartialList;
import com.zenobase.json.Nodes;
import com.zenobase.repositories.Index;
import com.zenobase.repositories.IndexManager;
import com.zenobase.repositories.OpenSearchTestSupport;
import jakarta.json.Json;
import java.io.IOException;
import java.util.Base64;
import java.util.Random;
import org.junit.jupiter.api.Test;
import org.opensearch.client.opensearch.OpenSearchClient;
import org.opensearch.client.opensearch.generic.Requests;

public class SnapshotManagerTest extends OpenSearchTestSupport {

	@Test
	public void testLocalSnapshotLifecycle() {
		IndexManager local = new IndexManager(getClientFactory(), "", "us-east-1", "");
		SnapshotManager snapshots = local.getSnapshotManager();

		assertThat(snapshots.findAll(0, 10)).as("no snapshots initially").isEmpty();

		snapshots.snapshot();

		PartialList<Snapshot> after = snapshots.findAll(0, 10);
		assertThat(after).hasSize(1);
		assertThat(after.getTotal()).isEqualTo(1L);
		Snapshot created = after.get(0);
		assertThat(created.toJson().get("state").asText()).isEqualTo("success");

		assertThat(snapshots.delete(created.getId())).isTrue();
		assertThat(snapshots.findAll(0, 10)).as("snapshot cleaned up").isEmpty();
	}

	@Test
	public void testStartDoesNotWait() throws IOException {
		OpenSearchClient client = getClientFactory().createClient();
		// Throttled so that the snapshot can't complete before the test looks at it
		client
			.generic()
			.execute(
				Requests.builder()
					.endpoint("/_snapshot/throttled")
					.method("PUT")
					.json(
						Json.createObjectBuilder()
							.add("type", "fs")
							.add(
								"settings",
								Json.createObjectBuilder()
									.add("location", "throttled")
									.add("max_snapshot_bytes_per_sec", "1kb")
							)
					)
					.build()
			)
			.close();
		byte[] bytes = new byte[500_000];
		new Random(0).nextBytes(bytes);
		Index index = getManager().getIndex("incompressible");
		index.create(0);
		index.store("1", Nodes.newObject().put("data", Base64.getEncoder().encodeToString(bytes)), true);
		SnapshotManager snapshots = new SnapshotManager(client, "throttled");

		snapshots.start();

		PartialList<Snapshot> started = snapshots.findAll(0, 10);
		assertThat(started).hasSize(1);
		assertThat(started.get(0).toJson().get("state").asText()).isEqualTo("in progress");

		snapshots.delete(started.get(0).getId());
	}
}
