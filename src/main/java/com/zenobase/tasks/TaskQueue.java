package com.zenobase.tasks;

import com.zenobase.repositories.TaskRepository;
import com.zenobase.tasks.Refresh.Priority;
import jakarta.inject.Inject;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Queue;
import java.util.Set;
import java.util.TreeMap;
import org.joda.time.DateTime;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Runs task refreshes on virtual threads, interactive ones first, limiting how many run at once: overall, and per
 * external service (see {@link TaskManager#maxConcurrency()}). Queued refreshes are lost on shutdown.
 */
public class TaskQueue {

	private static final Logger logger = LoggerFactory.getLogger(TaskQueue.class);

	private static final int MAX_CONCURRENCY = 8;
	private static final Duration CLOSE_TIMEOUT = Duration.ofSeconds(10);
	private static final Duration RETENTION = Duration.ofHours(3);

	private final TaskRefresher refresher;
	private final TaskRepository tasks;
	private final TaskManagerRegistry registry;
	private final int maxConcurrency;
	private final Duration retention;

	// All guarded by this.
	private final Map<String, Refresh> refreshes = new HashMap<>();
	private final Map<String, Refresh> latestByTask = new HashMap<>();
	private final Queue<Refresh> settled = new ArrayDeque<>();
	private final Set<Refresh> interactive = new LinkedHashSet<>();
	private final Set<Refresh> background = new LinkedHashSet<>();
	private final Map<String, Integer> runningByService = new HashMap<>();
	private final Backlog backlog = new Backlog();
	private int running;
	private boolean closed;

	@Inject
	public TaskQueue(TaskRefresher refresher, TaskRepository tasks, TaskManagerRegistry registry) {
		this(refresher, tasks, registry, MAX_CONCURRENCY, RETENTION);
	}

	TaskQueue(
		TaskRefresher refresher,
		TaskRepository tasks,
		TaskManagerRegistry registry,
		int maxConcurrency,
		Duration retention
	) {
		this.refresher = refresher;
		this.tasks = tasks;
		this.registry = registry;
		this.maxConcurrency = maxConcurrency;
		this.retention = retention;
	}

	/** Queues a refresh of the task, or returns the one that is already queued or running. */
	public synchronized Refresh enqueue(Task task, Priority priority) {
		purge();
		Refresh latest = latestByTask.get(task.getId());
		if (latest != null && !latest.isSettled()) {
			if (priority == Priority.INTERACTIVE && background.remove(latest)) {
				latest.promote();
				interactive.add(latest);
				startEligible();
			}
			return latest;
		}
		TaskManager manager = registry.exists(task.getType()) ? registry.find(task.getType()) : null;
		var refresh =
			manager != null
				? new Refresh(task, priority, manager.getService(), manager.maxConcurrency())
				: new Refresh(task, priority, task.getType(), Integer.MAX_VALUE);
		refreshes.put(refresh.getId(), refresh);
		latestByTask.put(task.getId(), refresh);
		if (priority == Priority.INTERACTIVE) {
			interactive.add(refresh);
		} else {
			background.add(refresh);
			backlog.add(refresh);
		}
		startEligible();
		return refresh;
	}

	public synchronized @Nullable Refresh find(String refreshId) {
		purge();
		return refreshes.get(refreshId);
	}

	public synchronized @Nullable Refresh findLatest(Task task) {
		purge();
		return latestByTask.get(task.getId());
	}

	/** Drops queued refreshes, and gives running ones some time to save their results. */
	public synchronized void close() {
		closed = true;
		long deadline = System.nanoTime() + CLOSE_TIMEOUT.toNanos();
		try {
			for (long left = CLOSE_TIMEOUT.toMillis(); running > 0 && left > 0; ) {
				wait(left);
				left = Duration.ofNanos(deadline - System.nanoTime()).toMillis();
			}
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
		}
		if (running > 0) {
			logger.warn("Closing with {} refreshes still running", running);
		}
	}

	private void purge() {
		DateTime limit = DateTime.now().minus(retention.toMillis());
		while (!settled.isEmpty() && !Objects.requireNonNull(settled.peek().getFinished()).isAfter(limit)) {
			Refresh expired = settled.remove();
			refreshes.remove(expired.getId());
			latestByTask.remove(expired.getTaskId(), expired);
		}
	}

	private void startEligible() {
		startEligible(interactive);
		startEligible(background);
	}

	private void startEligible(Set<Refresh> queue) {
		for (Iterator<Refresh> i = queue.iterator(); !closed && running < maxConcurrency && i.hasNext(); ) {
			Refresh refresh = i.next();
			if (runningByService.getOrDefault(refresh.getService(), 0) < refresh.getMaxConcurrency()) {
				i.remove();
				++running;
				runningByService.merge(refresh.getService(), 1, Integer::sum);
				refresh.start();
				long waited = System.currentTimeMillis() - refresh.getCreated().getMillis();
				logger.info("Refreshing {} after waiting {} ms", refresh, waited);
				backlog.started(refresh, waited);
				Thread.ofVirtual()
					.name("refresh-" + refresh.getId())
					.start(() -> run(refresh));
			}
		}
	}

	private void run(Refresh refresh) {
		Throwable failure = null;
		try {
			// The task may have changed or been deleted since it was queued.
			Task task = tasks.find(refresh.getTaskId());
			if (task != null) {
				refresher.refresh(task);
			} else {
				logger.info("Skipping {}: no longer exists", refresh);
			}
		} catch (Throwable e) {
			failure = e;
		}
		settle(refresh, failure);
		if (failure != null) {
			log(refresh, failure);
		}
	}

	private synchronized void settle(Refresh refresh, @Nullable Throwable failure) {
		refresh.settle(failure);
		settled.add(refresh);
		--running;
		runningByService.computeIfPresent(refresh.getService(), (k, n) -> n > 1 ? n - 1 : null);
		backlog.settled(refresh);
		startEligible();
		notifyAll();
	}

	private static void log(Refresh refresh, Throwable e) {
		if (Refresh.Failure.of(e).error() == Refresh.ErrorCode.ERROR) {
			logger.error("Couldn't refresh {}", refresh, e);
		} else {
			logger.warn("Couldn't refresh {}: {}", refresh, e.getMessage());
		}
	}

	/** Refreshes queued in the background since there last were none, for a summary once all of them settled. */
	private static class Backlog {

		private final Set<Refresh> pending = new LinkedHashSet<>();
		private final Map<String, Integer> outcomes = new TreeMap<>();
		private long begin;
		private long longestWait;

		void add(Refresh refresh) {
			if (pending.isEmpty()) {
				outcomes.clear();
				begin = refresh.getCreated().getMillis();
				longestWait = 0;
			}
			pending.add(refresh);
		}

		void started(Refresh refresh, long waited) {
			if (pending.contains(refresh)) {
				longestWait = Math.max(longestWait, waited);
			}
		}

		void settled(Refresh refresh) {
			if (pending.remove(refresh)) {
				Refresh.Failure failure = refresh.getFailure();
				outcomes.merge(failure != null ? failure.error().toString() : "succeeded", 1, Integer::sum);
				if (pending.isEmpty()) {
					logger.warn(
						"Finished background refreshes in {} ms, longest wait {} ms: {}",
						System.currentTimeMillis() - begin,
						longestWait,
						outcomes
					);
				}
			}
		}
	}
}
