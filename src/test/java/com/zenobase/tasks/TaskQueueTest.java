package com.zenobase.tasks;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.zenobase.json.Nodes;
import com.zenobase.models.Identity;
import com.zenobase.oauth.Authorization;
import com.zenobase.repositories.TaskRepository;
import com.zenobase.services.QuotaException;
import com.zenobase.tasks.Refresh.Priority;
import com.zenobase.tasks.Refresh.State;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

public class TaskQueueTest {

	private static final Duration TIMEOUT = Duration.ofSeconds(2);

	private final Identity principal = new Identity();
	private final TaskRefresher refresher = mock(TaskRefresher.class);
	private final TaskRepository tasks = mock(TaskRepository.class);
	private final TaskManagerRegistry registry = mock(TaskManagerRegistry.class);
	private final BlockingQueue<String> started = new LinkedBlockingQueue<>();
	private final Map<String, CountDownLatch> blocked = new ConcurrentHashMap<>();

	@Test
	public void testRunsCurrentVersionOfTask() {
		Task task = newTask("test");
		Task current = task.copy();
		current.setMarker("newer");
		when(tasks.find(task.getId())).thenReturn(current);
		TaskQueue queue = newQueue(1);

		Refresh refresh = queue.enqueue(task, Priority.BACKGROUND);
		refresh.await(TIMEOUT);

		verify(refresher).refresh(current);
		assertThat(queue.find(refresh.getId())).isSameAs(refresh);
		assertThat(queue.findLatest(task)).isSameAs(refresh);
		assertThat(refresh.toJson().path("finished").isTextual()).isTrue();
		assertThat(withoutTimes(refresh)).isEqualTo(
			Nodes.newObject()
				.put("@id", refresh.getId())
				.put("task", task.getId())
				.put("type", "test")
				.put("priority", "background")
				.put("state", "succeeded")
		);
		assertThat(refresh.isPermitted(new Authorization(principal))).isTrue();
		assertThat(refresh.isPermitted(new Authorization(new Identity()))).isFalse();
		assertThat(refresh.isPermitted(new Authorization(principal, null, "read"))).isFalse();
	}

	@Test
	public void testSkipsDeletedTask() {
		Refresh refresh = newQueue(1).enqueue(newTask("test"), Priority.INTERACTIVE);
		refresh.await(TIMEOUT);

		assertThat(refresh.getState()).isEqualTo(State.SUCCEEDED);
		verifyNoInteractions(refresher);
	}

	static Stream<Arguments> failures() {
		var credentials = new OAuthCredentials("test", new Identity());
		credentials.setAuthorizationUrl("https://example.com/authorize");
		return Stream.of(
			Arguments.of(
				new MissingCredentialsException("test"),
				Nodes.newObject().put("error", "missing-credentials").put("credentials", "test")
			),
			Arguments.of(
				new IncompleteCredentialsException(credentials),
				Nodes.newObject()
					.put("error", "incomplete-credentials")
					.put("authorizationUrl", "https://example.com/authorize")
			),
			Arguments.of(
				new AccessRefusedException("Pro Required"),
				Nodes.newObject().put("error", "access-refused").put("message", "Pro Required")
			),
			Arguments.of(new QuotaException(1, 2), Nodes.newObject().put("error", "quota")),
			Arguments.of(
				new InvalidStatusException("https://example.com", 503, "secret"),
				Nodes.newObject().put("error", "unavailable")
			),
			Arguments.of(new NoClassDefFoundError("secret"), Nodes.newObject().put("error", "error"))
		);
	}

	@ParameterizedTest
	@MethodSource("failures")
	public void testFailure(Throwable failure, ObjectNode expected) {
		Task task = storedTask("test");
		doThrow(failure).doNothing().when(refresher).refresh(any());
		TaskQueue queue = newQueue(1);

		Refresh refresh = queue.enqueue(task, Priority.INTERACTIVE);
		refresh.await(TIMEOUT);

		ObjectNode node = withoutTimes(refresh);
		assertThat(node.path("state").textValue()).isEqualTo("failed");
		node.remove(List.of("@id", "task", "type", "priority", "state"));
		assertThat(node).isEqualTo(expected);

		// The failure gave back its permit, and the task can be tried again.
		Refresh retry = queue.enqueue(task, Priority.INTERACTIVE);
		retry.await(TIMEOUT);
		assertThat(retry).isNotSameAs(refresh);
		assertThat(retry.getState()).isEqualTo(State.SUCCEEDED);
	}

	@Test
	public void testInteractiveGoesFirstAndPromotesQueued() throws Exception {
		TaskQueue queue = newQueue(1);
		Task running = blockingTask("a");
		Task background = blockingTask("b");
		Task promoted = blockingTask("c");
		Task interactive = blockingTask("d");

		Refresh first = queue.enqueue(running, Priority.BACKGROUND);
		assertStarted(running);
		queue.enqueue(background, Priority.BACKGROUND);
		Refresh queued = queue.enqueue(promoted, Priority.BACKGROUND);
		queue.enqueue(interactive, Priority.INTERACTIVE);

		assertThat(queue.enqueue(running, Priority.INTERACTIVE)).isSameAs(first);
		assertThat(first.getState()).isEqualTo(State.RUNNING);
		assertThat(queue.enqueue(promoted, Priority.INTERACTIVE)).isSameAs(queued);
		assertThat(queued.getState()).isEqualTo(State.QUEUED);
		assertThat(queued.getPriority()).isEqualTo(Priority.INTERACTIVE);

		for (Task task : List.of(running, interactive, promoted, background)) {
			if (task != running) {
				assertStarted(task);
			}
			assertThat(started).isEmpty();
			finish(task);
		}
	}

	@Test
	public void testServiceAtItsLimitDoesNotHoldUpOthers() throws Exception {
		// Two task types that share a service, and its limit.
		limit("steps", "throttled", 1);
		limit("sleep", "throttled", 1);
		TaskQueue queue = newQueue(2);
		Task steps = blockingTask("steps");
		Task sleep = blockingTask("sleep");
		Task other = blockingTask("other");

		queue.enqueue(steps, Priority.INTERACTIVE);
		assertStarted(steps);
		Refresh waiting = queue.enqueue(sleep, Priority.INTERACTIVE);
		queue.enqueue(other, Priority.BACKGROUND);
		assertStarted(other);
		assertThat(waiting.getState()).isEqualTo(State.QUEUED);

		finish(steps);
		assertStarted(sleep);
		finish(sleep);
		finish(other);
	}

	@Test
	public void testForgetsSettledRefreshesOnly() throws Exception {
		TaskQueue queue = new TaskQueue(refresher, tasks, registry, 2, Duration.ZERO);
		Task running = blockingTask("a");
		Task done = storedTask("b");

		Refresh kept = queue.enqueue(running, Priority.INTERACTIVE);
		assertStarted(running);
		Refresh expired = queue.enqueue(done, Priority.INTERACTIVE);
		expired.await(TIMEOUT);

		// settling and its bookkeeping happen under the same lock, so this is never too early
		assertThat(queue.find(expired.getId())).isNull();
		assertThat(queue.findLatest(done)).isNull();
		assertThat(queue.find(kept.getId())).isSameAs(kept);
		finish(running);
	}

	@Test
	public void testCloseWaitsForRunningAndDropsQueued() throws Exception {
		TaskQueue queue = newQueue(1);
		Task running = blockingTask("a");
		Task queued = blockingTask("b");
		Refresh first = queue.enqueue(running, Priority.INTERACTIVE);
		assertStarted(running);
		queue.enqueue(queued, Priority.INTERACTIVE);

		Thread closing = Thread.ofVirtual().start(queue::close);
		assertThat(closing.join(Duration.ofMillis(100))).isFalse();
		finish(running);
		assertThat(closing.join(TIMEOUT)).isTrue();

		assertThat(first.getState()).isEqualTo(State.SUCCEEDED);
		verify(refresher, after(100).never()).refresh(queued);
	}

	private TaskQueue newQueue(int maxConcurrency) {
		return new TaskQueue(refresher, tasks, registry, maxConcurrency, Duration.ofHours(1));
	}

	private Task newTask(String type) {
		return new Task(type, "bucket", principal);
	}

	private Task storedTask(String type) {
		Task task = newTask(type);
		when(tasks.find(task.getId())).thenReturn(task);
		return task;
	}

	/** A task whose refresh runs until {@link #finish}. */
	private Task blockingTask(String type) {
		Task task = storedTask(type);
		blocked.put(task.getId(), new CountDownLatch(1));
		doAnswer(invocation -> {
			started.add(task.getId());
			blocked.get(task.getId()).await();
			return null;
		})
			.when(refresher)
			.refresh(task);
		return task;
	}

	private void assertStarted(Task task) throws InterruptedException {
		assertThat(started.poll(TIMEOUT.toMillis(), TimeUnit.MILLISECONDS)).isEqualTo(task.getId());
	}

	private void finish(Task task) {
		blocked.get(task.getId()).countDown();
	}

	private void limit(String type, String service, int maxConcurrency) {
		TaskManager manager = mock(TaskManager.class);
		when(manager.getService()).thenReturn(service);
		when(manager.maxConcurrency()).thenReturn(maxConcurrency);
		when(registry.exists(type)).thenReturn(true);
		when(registry.find(type)).thenReturn(manager);
	}

	private static ObjectNode withoutTimes(Refresh refresh) {
		ObjectNode node = refresh.toJson();
		node.remove(List.of("created", "finished"));
		return node;
	}
}
