package com.zenobase.tasks;

import com.google.common.util.concurrent.RateLimiter;

/** Rate limiters for external API calls; unlimited when {@code zenobase.rateLimits.disabled} is set. */
public final class RateLimiters {

	/**
	 * How many refreshes may run at once against a service with a rate limiter. Refreshes count towards the global limit
	 * while they wait for the rate limiter, so this keeps one throttled service from holding up all the others.
	 */
	public static final int MAX_CONCURRENCY = 2;

	private static final boolean DISABLED = Boolean.getBoolean("zenobase.rateLimits.disabled");

	private RateLimiters() {}

	public static RateLimiter create(double permitsPerSecond) {
		return RateLimiter.create(DISABLED ? Double.MAX_VALUE : permitsPerSecond);
	}
}
