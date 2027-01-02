package com.zenobase.controllers;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.zenobase.commands.Command;
import com.zenobase.commands.DeleteTaskCommand;
import com.zenobase.commands.UpdateTaskCommand;
import com.zenobase.models.Bucket;
import com.zenobase.models.Role;
import com.zenobase.oauth.Authorization;
import com.zenobase.repositories.BucketRepository;
import com.zenobase.repositories.TaskRepository;
import com.zenobase.repositories.UserRepository;
import com.zenobase.services.Bus;
import com.zenobase.services.CommandDispatcher;
import com.zenobase.tasks.Refresh;
import com.zenobase.tasks.Task;
import com.zenobase.tasks.TaskManagerRegistry;
import com.zenobase.tasks.TaskQueue;
import io.helidon.webserver.http.ServerRequest;
import io.helidon.webserver.http.ServerResponse;
import jakarta.inject.Inject;
import java.time.Duration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class TaskController extends ControllerSupport {

	private static final Logger logger = LoggerFactory.getLogger(TaskController.class);

	private static final Duration MAX_WAIT = Duration.ofSeconds(30);

	private final CommandDispatcher dispatcher;
	private final TaskManagerRegistry registry;
	private final TaskRepository tasks;
	private final BucketRepository buckets;
	private final UserRepository users;
	private final TaskQueue queue;
	private final Bus bus;

	@Inject
	public TaskController(
		AuthorizationContext security,
		CommandDispatcher dispatcher,
		TaskManagerRegistry registry,
		TaskRepository tasks,
		BucketRepository buckets,
		UserRepository users,
		TaskQueue queue,
		Bus bus
	) {
		super(security);
		this.dispatcher = dispatcher;
		this.registry = registry;
		this.tasks = tasks;
		this.buckets = buckets;
		this.users = users;
		this.queue = queue;
		this.bus = bus;
	}

	public void get(ServerRequest req, ServerResponse res) {
		String taskId = req.path().pathParameters().get("taskId");
		Authorization auth = requireAuthorization(req);
		Task task = requireFound(tasks.find(taskId));
		requirePermission(task.isPermitted(auth) || isFirstPartySuperuser(users, auth));
		if (task.isStale() && !bus.isReadOnly()) {
			Bucket bucket = buckets.find(task.getBucketId());
			if (bucket != null && bucket.isArchived()) {
				logger.info(
					"Skipping refresh of stale task {} because bucket {} is archived",
					task.getId(),
					bucket.getId()
				);
			} else {
				refresh(task, res);
			}
		}
		sendOk(res, task.toJson());
	}

	/**
	 * For web clients that don't use {@code /refreshes/} yet: they don't ask again, so this waits for the outcome, and
	 * reports it the way they expect.
	 */
	private void refresh(Task task, ServerResponse res) {
		Refresh refresh = queue.enqueue(task, Refresh.Priority.INTERACTIVE);
		refresh.await(MAX_WAIT);
		Refresh.Failure failure = refresh.getFailure();
		if (failure != null) {
			switch (failure.error()) {
				case MISSING_CREDENTIALS -> setHeader(res, "X-Credentials", failure.detail());
				case INCOMPLETE_CREDENTIALS -> setHeader(res, "Link", "<" + failure.detail() + ">");
				case ACCESS_REFUSED -> throw ResponseStatusException.failedDependency(String.valueOf(failure.detail()));
				case QUOTA -> throw ResponseStatusException.forbidden("quota exceeded");
				case UNAVAILABLE -> throw ResponseStatusException.serviceUnavailable("external service unavailable");
				case ERROR -> throw ResponseStatusException.internalServerError("internal error");
			}
		}
	}

	public void update(ServerRequest req, ServerResponse res) {
		String taskId = req.path().pathParameters().get("taskId");
		Authorization auth = requireAuthorization(req);
		Task task = requireFound(tasks.find(taskId));
		requirePermission(task.isPermitted(auth));
		Bucket bucket = buckets.find(task.getBucketId());
		if (bucket != null) {
			requireNotArchived(bucket);
		}
		if (!registry.exists(task.getType())) {
			throw ResponseStatusException.badRequest("unsupported task type: " + task.getType());
		}
		ObjectNode body = body(req);
		if (body.size() != 1) {
			throw ResponseStatusException.badRequest("no data");
		}
		Command command = null;
		ObjectNode settings = Task.SETTINGS.getValue(body);
		if (settings != null) {
			command = UpdateTaskCommand.builder(task).set(Task.SETTINGS, task.getSettings(), settings).build();
		}
		if (command == null) {
			throw ResponseStatusException.badRequest("nothing to do");
		}
		requireNotSuspended(auth);
		String commandId = dispatcher.dispatch(command);
		setHeader(res, COMMAND_ID, commandId);
		sendNoContent(res);
	}

	public void delete(ServerRequest req, ServerResponse res) {
		String taskId = req.path().pathParameters().get("taskId");
		Authorization auth = requireAuthorization(req);
		requireFirstParty(auth);
		Task task = requireFound(tasks.find(taskId));
		Bucket bucket = buckets.find(task.getBucketId());
		boolean permitted = bucket != null ? bucket.hasRole(auth, Role.OWNER) : task.isPermitted(auth);
		requirePermission(permitted || isFirstPartySuperuser(users, auth));
		requireNotSuspended(auth);
		String commandId = dispatcher.dispatch(new DeleteTaskCommand(auth.getPrincipal(), task));
		setHeader(res, COMMAND_ID, commandId);
		sendNoContent(res);
	}
}
