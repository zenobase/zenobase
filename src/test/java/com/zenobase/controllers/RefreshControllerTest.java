package com.zenobase.controllers;

import static com.zenobase.testing.ResultAssert.assertThat;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.google.inject.AbstractModule;
import com.google.inject.Injector;
import com.google.inject.Module;
import com.zenobase.auth.UserStateCache.UserState;
import com.zenobase.json.Nodes;
import com.zenobase.models.Bucket;
import com.zenobase.models.Identity;
import com.zenobase.models.User;
import com.zenobase.oauth.Authorization;
import com.zenobase.repositories.BucketRepository;
import com.zenobase.repositories.TaskRepository;
import com.zenobase.repositories.UserRepository;
import com.zenobase.tasks.Refresh;
import com.zenobase.tasks.Task;
import com.zenobase.tasks.TaskManager;
import com.zenobase.tasks.TaskManagerRegistry;
import com.zenobase.tasks.TaskQueue;
import com.zenobase.tasks.TaskRefresher;
import io.helidon.webclient.http1.Http1ClientResponse;
import io.helidon.webserver.http.HttpRouting;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import org.joda.time.DateTime;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

public class RefreshControllerTest extends ControllerTestSupport {

	private final AuthorizationContext auth = mock(AuthorizationContext.class);
	private final TaskManagerRegistry registry = mock(TaskManagerRegistry.class);
	private final TaskRepository tasks = mock(TaskRepository.class);
	private final BucketRepository buckets = mock(BucketRepository.class);
	private final UserRepository users = mock(UserRepository.class);
	private final TaskRefresher refresher = mock(TaskRefresher.class);
	private final TaskQueue queue = new TaskQueue(refresher, tasks, registry);
	private final User user = new User("tester");
	private final Bucket bucket = new Bucket();
	private final Task task = new Task("test", bucket.getId(), user.asIdentity());
	private final CountDownLatch release = new CountDownLatch(1);

	@Override
	protected Module module() {
		return new AbstractModule() {
			@Override
			protected void configure() {
				bind(AuthorizationContext.class).toInstance(auth);
				bind(TaskManagerRegistry.class).toInstance(registry);
				bind(TaskRepository.class).toInstance(tasks);
				bind(BucketRepository.class).toInstance(buckets);
				bind(UserRepository.class).toInstance(users);
				bind(TaskQueue.class).toInstance(queue);
			}
		};
	}

	@Override
	protected void routing(HttpRouting.Builder builder, Injector injector) {
		RefreshController controller = injector.getInstance(RefreshController.class);
		builder.post("/refreshes/", controller::post);
		builder.get("/refreshes/{refreshId}", controller::get);
	}

	@BeforeEach
	public void setUp() {
		TaskManager manager = mock(TaskManager.class);
		when(manager.getService()).thenReturn("test");
		when(manager.maxConcurrency()).thenReturn(1);
		when(registry.exists("test")).thenReturn(true);
		when(registry.find("test")).thenReturn(manager);
		when(auth.current(any())).thenReturn(new Authorization(user.asIdentity()));
		when(tasks.find(task.getId())).thenReturn(task);
		when(buckets.find(bucket.getId())).thenReturn(bucket);
		doAnswer(invocation -> {
			release.await();
			return null;
		})
			.when(refresher)
			.refresh(any());
	}

	@AfterEach
	public void tearDown() {
		release.countDown();
	}

	@Test
	public void testPostStaleTask() {
		Refresh refresh;
		try (Http1ClientResponse result = post()) {
			refresh = queue.findLatest(task);
			assertThat(result)
				.hasStatus(202)
				.hasHeader("Location", "/refreshes/" + refresh.getId())
				.hasHeader("Retry-After", "2")
				.hasContent(refresh.toJson());
		}
		try (Http1ClientResponse result = post()) {
			assertThat(result)
				.hasStatus(202)
				.hasHeader("Location", "/refreshes/" + refresh.getId());
		}
		try (Http1ClientResponse result = get(refresh.getId())) {
			assertThat(result).hasStatus(200).hasHeader("Retry-After", "2").hasContent(refresh.toJson());
		}
		release.countDown();
		refresh.await(Duration.ofSeconds(2));
		try (Http1ClientResponse result = get(refresh.getId())) {
			assertThat(result).hasStatus(200).hasHeader("Retry-After", null).hasContent(refresh.toJson());
		}
	}

	@Test
	public void testPostFreshTask() {
		release.countDown();
		task.setCompleted(DateTime.now());
		// Ran recently, but the refresh is gone, e.g. after a restart.
		try (Http1ClientResponse result = post()) {
			assertThat(result).hasStatus(202);
		}
		Refresh refresh = queue.findLatest(task);
		refresh.await(Duration.ofSeconds(2));
		try (Http1ClientResponse result = post()) {
			assertThat(result)
				.hasStatus(303)
				.hasHeader("Location", "/refreshes/" + refresh.getId())
				.isEmpty();
		}
		// Reverting the run makes the task stale again.
		task.setCompleted(DateTime.now().minusHours(1));
		try (Http1ClientResponse result = post()) {
			assertThat(result).hasStatus(202);
		}
		assertThat(queue.findLatest(task)).isNotSameAs(refresh);
	}

	@Test
	public void testPostAsSuperuser() {
		Identity superuser = new Identity();
		when(auth.current(any())).thenReturn(new Authorization(superuser));
		when(users.isSuperuser(superuser)).thenReturn(true);
		try (Http1ClientResponse result = post()) {
			assertThat(result).hasStatus(202);
		}
	}

	@Test
	public void testPostRejected() {
		assertRejected(Nodes.newObject(), 400);
		assertRejected(Nodes.newObject("task", "unknown"), 400);

		bucket.setArchived(true);
		assertRejected(409);
		bucket.setArchived(false);

		when(registry.exists("test")).thenReturn(false);
		assertRejected(400);
		when(registry.exists("test")).thenReturn(true);

		when(auth.userState(user.asIdentity())).thenReturn(UserState.SUSPENDED);
		assertRejected(403);

		when(auth.current(any())).thenReturn(new Authorization(user.asIdentity(), null, "read"));
		assertRejected(403);

		Identity other = new Identity();
		when(auth.current(any())).thenReturn(new Authorization(other));
		assertRejected(403);

		when(users.isSuperuser(other)).thenReturn(true);
		when(auth.current(any())).thenReturn(new Authorization(other, null, "read"));
		assertRejected(403);

		when(auth.current(any())).thenReturn(null);
		assertRejected(401);
	}

	@Test
	public void testGetPermissions() {
		Refresh refresh = queue.enqueue(task, Refresh.Priority.BACKGROUND);
		assertGet("unknown", 404);

		Identity other = new Identity();
		when(auth.current(any())).thenReturn(new Authorization(other));
		assertGet(refresh.getId(), 403);

		when(users.isSuperuser(other)).thenReturn(true);
		assertGet(refresh.getId(), 200);

		when(auth.current(any())).thenReturn(new Authorization(other, null, "read"));
		assertGet(refresh.getId(), 403);

		when(auth.current(any())).thenReturn(null);
		assertGet(refresh.getId(), 401);
	}

	private void assertRejected(int status) {
		assertRejected(Nodes.newObject("task", task.getId()), status);
	}

	private void assertRejected(ObjectNode body, int status) {
		try (Http1ClientResponse result = post(body)) {
			assertThat(result).hasStatus(status);
		}
		verifyNoInteractions(refresher);
	}

	private void assertGet(String refreshId, int status) {
		try (Http1ClientResponse result = get(refreshId)) {
			assertThat(result).hasStatus(status);
		}
	}

	private Http1ClientResponse post() {
		return post(Nodes.newObject("task", task.getId()));
	}

	private Http1ClientResponse post(ObjectNode body) {
		return client.post("/refreshes/").followRedirects(false).submit(body);
	}

	private Http1ClientResponse get(String refreshId) {
		return client.get("/refreshes/" + refreshId).request();
	}
}
