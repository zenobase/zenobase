package com.zenobase.tasks;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.zenobase.commands.Command;
import com.zenobase.models.Identity;
import org.jspecify.annotations.Nullable;

public abstract class TaskManager {

	private final String type;

	protected TaskManager(String type) {
		this.type = type;
	}

	public String getType() {
		return type;
	}

	/** The external service this manager calls. Managers of the same service share its concurrency limit. */
	public String getService() {
		return type;
	}

	/**
	 * How many refreshes may run against the service at once. Managers with a rate limiter should return
	 * {@link RateLimiters#MAX_CONCURRENCY}.
	 */
	public int maxConcurrency() {
		return Integer.MAX_VALUE;
	}

	public abstract Task newTask(String bucketId, Identity principal, ObjectNode settings);

	public abstract @Nullable Command execute(Task task);
}
