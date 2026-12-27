package com.zenobase.jobs;

import com.google.common.base.Stopwatch;
import com.google.common.collect.Iterables;
import com.zenobase.models.Bucket;
import com.zenobase.models.Identity;
import com.zenobase.models.Role;
import com.zenobase.models.User;
import com.zenobase.queries.BucketQuery;
import com.zenobase.queries.TaskQuery;
import com.zenobase.queries.UserQuery;
import com.zenobase.repositories.BucketRepository;
import com.zenobase.repositories.TaskRepository;
import com.zenobase.repositories.UserRepository;
import com.zenobase.tasks.CredentialsException;
import com.zenobase.tasks.ExternalServiceErrors;
import com.zenobase.tasks.Task;
import com.zenobase.tasks.TaskRefresher;
import jakarta.inject.Inject;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.joda.time.LocalTime;
import org.joda.time.Period;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class BucketRefreshJob extends Job {

	private static final Logger logger = LoggerFactory.getLogger(BucketRefreshJob.class);

	private final BucketRepository buckets;
	private final UserRepository users;
	private final TaskRepository tasks;
	private final TaskRefresher refresher;

	@Inject
	public BucketRefreshJob(
		BucketRepository buckets,
		UserRepository users,
		TaskRepository tasks,
		TaskRefresher refresher
	) {
		super("refresh buckets", new LocalTime(2, 0), Period.hours(6));
		this.buckets = buckets;
		this.users = users;
		this.tasks = tasks;
		this.refresher = refresher;
	}

	@Override
	public void run() {
		Stopwatch timer = Stopwatch.createStarted();
		var counter = new AtomicInteger();
		logger.warn("Refreshing buckets...");
		// Only users with a quota get their buckets refreshed.
		Map<Identity, User> owners = new HashMap<>();
		users.find(new UserQuery().hasQuota(), user -> owners.put(user.asIdentity(), user));
		buckets.find(new BucketQuery().isRefreshable().includeArchived(false), bucket -> {
			User owner = owners.get(Iterables.getOnlyElement(bucket.getPrincipals(Role.OWNER)));
			if (owner != null) {
				try {
					for (Task task : tasks.find(
						new TaskQuery().bucketEqualTo(bucket.getId()),
						TaskQuery.orderByCreated(true),
						0,
						100
					)) {
						if (refresh(task, bucket, owner)) {
							counter.incrementAndGet();
						}
					}
				} catch (Throwable e) {
					logger.error("Couldn't refresh bucket {} for {}", bucket.getId(), owner.getName(), e);
				}
			}
		});
		logger.warn("Refreshed {} buckets in {} ms", counter, timer.elapsed(TimeUnit.MILLISECONDS));
	}

	private boolean refresh(Task task, Bucket bucket, User owner) {
		try {
			refresher.refresh(task, bucket);
			return true;
		} catch (Throwable e) {
			if (e instanceof CredentialsException || ExternalServiceErrors.isTransient(e)) {
				logger.warn(
					"Couldn't refresh task {} ({}) in bucket {} for {}: {}",
					task.getId(),
					task.getType(),
					bucket.getId(),
					owner.getName(),
					e.getMessage()
				);
			} else {
				logger.error(
					"Couldn't refresh task {} ({}) in bucket {} for {}",
					task.getId(),
					task.getType(),
					bucket.getId(),
					owner.getName(),
					e
				);
			}
			return false;
		}
	}
}
