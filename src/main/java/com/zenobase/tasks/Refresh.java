package com.zenobase.tasks;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.zenobase.common.Generator;
import com.zenobase.json.Nodes;
import com.zenobase.models.Identity;
import com.zenobase.oauth.Authorization;
import com.zenobase.services.QuotaException;
import java.time.Duration;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.joda.time.DateTime;
import org.joda.time.DateTimeZone;
import org.jspecify.annotations.Nullable;

/** One run of a task in the {@link TaskQueue}. Lives in memory only. */
public class Refresh {

	private final String id = Generator.id();
	private final DateTime created = DateTime.now(DateTimeZone.UTC);
	private final CompletableFuture<Outcome> completion = new CompletableFuture<>();
	private final String taskId;
	private final String taskType;
	private final Identity principal;
	private final String service;
	private final int maxConcurrency;
	private volatile Priority priority;
	private volatile boolean started;

	Refresh(Task task, Priority priority, String service, int maxConcurrency) {
		this.taskId = task.getId();
		this.taskType = task.getType();
		this.principal = task.getPrincipal();
		this.priority = priority;
		this.service = service;
		this.maxConcurrency = maxConcurrency;
	}

	public String getId() {
		return id;
	}

	public String getTaskId() {
		return taskId;
	}

	String getService() {
		return service;
	}

	int getMaxConcurrency() {
		return maxConcurrency;
	}

	DateTime getCreated() {
		return created;
	}

	Priority getPriority() {
		return priority;
	}

	void promote() {
		priority = Priority.INTERACTIVE;
	}

	void start() {
		started = true;
	}

	void settle(@Nullable Throwable failure) {
		completion.complete(new Outcome(DateTime.now(DateTimeZone.UTC), failure != null ? Failure.of(failure) : null));
	}

	public State getState() {
		return getState(getOutcome());
	}

	private State getState(@Nullable Outcome outcome) {
		if (outcome != null) {
			return outcome.failure() == null ? State.SUCCEEDED : State.FAILED;
		}
		return started ? State.RUNNING : State.QUEUED;
	}

	public boolean isSettled() {
		return completion.isDone();
	}

	@Nullable
	DateTime getFinished() {
		Outcome outcome = getOutcome();
		return outcome != null ? outcome.finished() : null;
	}

	public @Nullable Failure getFailure() {
		Outcome outcome = getOutcome();
		return outcome != null ? outcome.failure() : null;
	}

	private @Nullable Outcome getOutcome() {
		return completion.getNow(null);
	}

	/** Waits until the refresh settles, but no longer than the timeout. */
	public void await(Duration timeout) {
		try {
			completion.get(timeout.toMillis(), TimeUnit.MILLISECONDS);
		} catch (TimeoutException e) {
			// still queued or running
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
		} catch (ExecutionException e) {
			throw new AssertionError(e);
		}
	}

	public boolean isPermitted(Authorization auth) {
		return auth.getScope() == null && principal.equals(auth.getPrincipal());
	}

	public ObjectNode toJson() {
		Outcome outcome = getOutcome();
		ObjectNode node = Nodes.newObject()
			.put("@id", id)
			.put("task", taskId)
			.put("type", taskType)
			.put("priority", toJson(priority))
			.put("state", toJson(getState(outcome)))
			.put("created", created.toString());
		if (outcome != null) {
			node.put("finished", outcome.finished().toString());
			if (outcome.failure() != null) {
				outcome.failure().addTo(node);
			}
		}
		return node;
	}

	@Override
	public String toString() {
		return "task %s (%s) for %s".formatted(taskId, taskType, principal);
	}

	private static String toJson(Enum<?> value) {
		return value.name().toLowerCase(Locale.ROOT).replace('_', '-');
	}

	public enum Priority {
		INTERACTIVE,
		BACKGROUND,
	}

	public enum State {
		QUEUED,
		RUNNING,
		SUCCEEDED,
		FAILED,
	}

	public enum ErrorCode {
		MISSING_CREDENTIALS("credentials"),
		INCOMPLETE_CREDENTIALS("authorizationUrl"),
		ACCESS_REFUSED("message"),
		QUOTA(null),
		UNAVAILABLE(null),
		ERROR(null);

		private final @Nullable String detailField;

		ErrorCode(@Nullable String detailField) {
			this.detailField = detailField;
		}

		@Override
		public String toString() {
			return toJson(this);
		}
	}

	private record Outcome(DateTime finished, @Nullable Failure failure) {}

	/** Why a refresh failed, with what the client needs to know about it. */
	public record Failure(ErrorCode error, @Nullable String detail) {
		static Failure of(Throwable e) {
			return switch (e) {
				case MissingCredentialsException missing -> new Failure(
					ErrorCode.MISSING_CREDENTIALS,
					missing.getExpectedType()
				);
				case IncompleteCredentialsException incomplete -> new Failure(
					ErrorCode.INCOMPLETE_CREDENTIALS,
					incomplete.getCredentials().getAuthorizationUrl()
				);
				case AccessRefusedException refused -> new Failure(ErrorCode.ACCESS_REFUSED, refused.getMessage());
				case QuotaException quota -> new Failure(ErrorCode.QUOTA, null);
				default -> new Failure(
					ExternalServiceErrors.isTransient(e) ? ErrorCode.UNAVAILABLE : ErrorCode.ERROR,
					null
				);
			};
		}

		private void addTo(ObjectNode node) {
			node.put("error", error.toString());
			if (detail != null) {
				node.put(error.detailField, detail);
			}
		}
	}
}
