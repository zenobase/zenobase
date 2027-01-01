package com.zenobase.jobs;

import com.google.common.collect.Lists;
import com.zenobase.common.DefaultPartialList;
import com.zenobase.common.PartialList;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import org.joda.time.DateTime;
import org.jspecify.annotations.Nullable;
import org.opensearch.client.opensearch.OpenSearchClient;
import org.opensearch.client.opensearch._types.OpenSearchException;
import org.opensearch.client.opensearch.snapshot.GetSnapshotResponse;
import org.opensearch.client.opensearch.snapshot.SnapshotInfo;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class SnapshotManager {

	private static final Logger logger = LoggerFactory.getLogger(SnapshotManager.class);

	private final OpenSearchClient client;
	private final String repositoryName;

	public SnapshotManager(OpenSearchClient client, String repositoryName) {
		this.client = client;
		this.repositoryName = repositoryName;
	}

	public PartialList<Snapshot> findAll(int offset, int limit) {
		try {
			List<Snapshot> snapshots = new ArrayList<>(limit);
			GetSnapshotResponse response = client.snapshot().get(g -> g.repository(repositoryName).snapshot("*"));
			List<SnapshotInfo> infos = Lists.reverse(response.snapshots());
			for (int i = offset; i < offset + limit && i < infos.size(); ++i) {
				snapshots.add(new Snapshot(infos.get(i)));
			}
			return DefaultPartialList.of(snapshots, response.snapshots().size());
		} catch (OpenSearchException e) {
			if (e.error().type().equals("snapshot_missing_exception")) {
				return DefaultPartialList.of(new ArrayList<>(), 0);
			}
			throw e;
		} catch (IOException e) {
			throw new RuntimeException(e);
		}
	}

	/**
	 * Creates a snapshot and waits for it to complete, which can take minutes if the repository is empty.
	 */
	public void snapshot() {
		String snapshotId = newSnapshotId();
		SnapshotInfo info = create(snapshotId, true);
		String state = info != null ? info.state() : null;
		if (!"SUCCESS".equals(state)) {
			throw new IllegalStateException("Snapshot " + snapshotId + " did not succeed: " + state);
		}
	}

	/**
	 * Starts a snapshot without waiting for it to complete; {@link #findAll} shows its state.
	 */
	public void start() {
		create(newSnapshotId(), false);
	}

	private static String newSnapshotId() {
		return String.valueOf(DateTime.now().getMillis() / 1000);
	}

	private @Nullable SnapshotInfo create(String snapshotId, boolean wait) {
		logger.info("Creating snapshot {}...", snapshotId);
		try {
			return client
				.snapshot()
				.create(c -> c.repository(repositoryName).snapshot(snapshotId).waitForCompletion(wait))
				.snapshot();
		} catch (IOException e) {
			throw new RuntimeException(e);
		}
	}

	public boolean delete(String snapshotId) {
		logger.info("Deleting snapshot {}...", snapshotId);
		try {
			return client
				.snapshot()
				.delete(d -> d.repository(repositoryName).snapshot(snapshotId))
				.acknowledged();
		} catch (IOException e) {
			throw new RuntimeException(e);
		}
	}
}
