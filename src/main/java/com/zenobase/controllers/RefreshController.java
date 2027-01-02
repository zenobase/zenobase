package com.zenobase.controllers;

import com.zenobase.json.TokenField;
import com.zenobase.models.Bucket;
import com.zenobase.oauth.Authorization;
import com.zenobase.repositories.BucketRepository;
import com.zenobase.repositories.TaskRepository;
import com.zenobase.repositories.UserRepository;
import com.zenobase.tasks.Refresh;
import com.zenobase.tasks.Task;
import com.zenobase.tasks.TaskManagerRegistry;
import com.zenobase.tasks.TaskQueue;
import io.helidon.http.Status;
import io.helidon.webserver.http.ServerRequest;
import io.helidon.webserver.http.ServerResponse;
import jakarta.inject.Inject;

public class RefreshController extends ControllerSupport {

	private static final TokenField TASK = new TokenField("task");
	private static final String RETRY_AFTER = "Retry-After";
	private static final String POLL_INTERVAL_SECONDS = "2";

	private final TaskQueue queue;
	private final TaskManagerRegistry registry;
	private final TaskRepository tasks;
	private final BucketRepository buckets;
	private final UserRepository users;

	@Inject
	public RefreshController(
		AuthorizationContext security,
		TaskQueue queue,
		TaskManagerRegistry registry,
		TaskRepository tasks,
		BucketRepository buckets,
		UserRepository users
	) {
		super(security);
		this.queue = queue;
		this.registry = registry;
		this.tasks = tasks;
		this.buckets = buckets;
		this.users = users;
	}

	public void post(ServerRequest req, ServerResponse res) {
		Authorization auth = requireAuthorization(req);
		String taskId = TASK.getValue(body(req));
		if (taskId == null) {
			throw ResponseStatusException.badRequest("bad request");
		}
		Task task = tasks.find(taskId);
		if (task == null) {
			throw ResponseStatusException.badRequest("task not found");
		}
		requirePermission(task.isPermitted(auth) || isFirstPartySuperuser(users, auth));
		Bucket bucket = buckets.find(task.getBucketId());
		if (bucket != null) {
			requireNotArchived(bucket);
		}
		if (!registry.exists(task.getType())) {
			throw ResponseStatusException.badRequest("unsupported task type: " + task.getType());
		}
		requireNotSuspended(auth);
		Refresh latest = queue.findLatest(task);
		if (latest != null && latest.getState() == Refresh.State.SUCCEEDED && !task.isStale()) {
			setHeader(res, LOCATION, location(latest));
			res.status(Status.SEE_OTHER_303).send();
			return;
		}
		Refresh refresh = queue.enqueue(task, Refresh.Priority.INTERACTIVE);
		setHeader(res, LOCATION, location(refresh));
		setHeader(res, RETRY_AFTER, POLL_INTERVAL_SECONDS);
		res.status(Status.ACCEPTED_202).send(refresh.toJson());
	}

	public void get(ServerRequest req, ServerResponse res) {
		Authorization auth = requireAuthorization(req);
		Refresh refresh = requireFound(queue.find(req.path().pathParameters().get("refreshId")));
		requirePermission(refresh.isPermitted(auth) || isFirstPartySuperuser(users, auth));
		if (!refresh.isSettled()) {
			setHeader(res, RETRY_AFTER, POLL_INTERVAL_SECONDS);
		}
		sendOk(res, refresh.toJson());
	}

	private static String location(Refresh refresh) {
		return "/refreshes/" + refresh.getId();
	}
}
