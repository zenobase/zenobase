package com.zenobase.tasks;

import com.google.common.util.concurrent.Striped;
import com.zenobase.commands.Command;
import com.zenobase.models.Bucket;
import com.zenobase.models.Role;
import com.zenobase.oauth.Authorization;
import com.zenobase.repositories.BucketRepository;
import com.zenobase.services.CommandDispatcher;
import io.sentry.ISpan;
import io.sentry.Sentry;
import io.sentry.SpanStatus;
import jakarta.inject.Inject;
import java.util.Objects;
import java.util.concurrent.locks.Lock;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class TaskRefresher {

	private static final Logger logger = LoggerFactory.getLogger(TaskRefresher.class);

	private final TaskManagerRegistry registry;
	private final BucketRepository buckets;
	private final CommandDispatcher dispatcher;
	// Tasks of the same user and service share credentials. Two of them refreshing an expired token at once would leave one
	// with a refresh token that the provider no longer accepts.
	private final Striped<Lock> credentialsLocks = Striped.lazyWeakLock(1024);

	@Inject
	public TaskRefresher(TaskManagerRegistry registry, BucketRepository buckets, CommandDispatcher dispatcher) {
		this.registry = registry;
		this.buckets = buckets;
		this.dispatcher = dispatcher;
	}

	public void refresh(Task task) {
		ISpan parent = Sentry.getSpan();
		ISpan span =
			parent != null
				? parent.startChild("task.refresh", task.getType())
				: Sentry.startTransaction("task.refresh", "task.refresh");
		span.setData("task.id", task.getId());
		span.setData("task.type", task.getType());
		try {
			doRefresh(task, buckets.find(task.getBucketId()));
			span.setStatus(SpanStatus.OK);
		} catch (AccessRefusedException e) {
			span.setStatus(SpanStatus.PERMISSION_DENIED);
			span.setData("task.refusal", e.getMessage());
			throw e;
		} catch (CredentialsException e) {
			// User needs to re-authorize: a known soft condition, not an internal error.
			span.setStatus(SpanStatus.UNAUTHENTICATED);
			throw e;
		} catch (Throwable e) {
			span.setStatus(ExternalServiceErrors.isTransient(e) ? SpanStatus.UNAVAILABLE : SpanStatus.INTERNAL_ERROR);
			span.setThrowable(e);
			throw e;
		} finally {
			span.finish();
		}
	}

	private void doRefresh(Task task, @Nullable Bucket bucket) {
		logger.info("Refreshing: {}", task.getId());
		if (bucket == null) {
			logger.warn("Task {} references a missing bucket: {}", task.getId(), task.getBucketId());
			return;
		}
		if (bucket.isArchived()) {
			logger.info("Skipping task {}: bucket {} is archived", task.getId(), bucket.getId());
			return;
		}
		if (!bucket.hasRole(new Authorization(task.getPrincipal()), Role.OWNER)) {
			logger.warn("Task {} does not belong to the bucket owner", task.getId());
			return;
		}
		if (!registry.exists(task.getType())) {
			logger.warn("Task {} is unsupported: {}", task.getId(), task.getType());
			return;
		}
		TaskManager manager = registry.find(task.getType());
		Command command = manager instanceof OAuthTaskManager oauth ? execute(oauth, task) : manager.execute(task);
		if (command != null) {
			dispatcher.dispatch(command);
		} else {
			logger.info("Task {} completed with nothing to do", task.getId());
		}
	}

	private @Nullable Command execute(OAuthTaskManager manager, Task task) {
		try {
			refreshToken(manager, task);
			return manager.execute(task);
		} catch (InvalidTokenException e) {
			recoverInvalidToken(manager, task, e);
			return manager.execute(task);
		}
	}

	private void refreshToken(OAuthTaskManager manager, Task task) {
		Lock lock = credentialsLock(manager, task);
		lock.lock();
		try {
			Command refresh = manager.refreshToken(task);
			if (refresh != null) {
				dispatcher.dispatch(refresh);
			}
		} finally {
			lock.unlock();
		}
	}

	/**
	 * Discards the rejected token, and throws IncompleteCredentialsException with a new authorization URL. Returns normally
	 * if another task has replaced the token in the meantime, so the new one is worth a try.
	 */
	private void recoverInvalidToken(OAuthTaskManager manager, Task task, InvalidTokenException e) {
		Lock lock = credentialsLock(manager, task);
		lock.lock();
		try {
			OAuthCredentials current = manager.reload(e);
			if (Objects.equals(current.getToken(), e.getCredentials().getToken())) {
				dispatcher.dispatch(manager.recoverInvalidToken(e));
				manager.reload(e);
				throw e;
			}
		} finally {
			lock.unlock();
		}
	}

	private Lock credentialsLock(OAuthTaskManager manager, Task task) {
		return credentialsLocks.get(manager.getService() + ":" + task.getPrincipal().id());
	}
}
