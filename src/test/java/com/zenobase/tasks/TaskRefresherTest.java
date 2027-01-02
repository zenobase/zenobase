package com.zenobase.tasks;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.*;

import com.zenobase.commands.Command;
import com.zenobase.common.Generator;
import com.zenobase.models.Bucket;
import com.zenobase.models.Role;
import com.zenobase.models.User;
import com.zenobase.repositories.BucketRepository;
import com.zenobase.services.CommandDispatcher;
import io.sentry.ISpan;
import io.sentry.Sentry;
import io.sentry.SpanStatus;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentMatchers;
import org.mockito.InOrder;
import org.mockito.MockedStatic;
import org.scribe.model.Token;

public class TaskRefresherTest {

	private final TaskManagerRegistry registry = mock(TaskManagerRegistry.class);
	private final TaskManager manager = mock(TaskManager.class);
	private final BucketRepository buckets = mock(BucketRepository.class);
	private final CommandDispatcher dispatcher = mock(CommandDispatcher.class);

	@Test
	public void test() {
		String taskType = "test";
		User user = new User("tester");
		Bucket bucket = new Bucket();
		bucket.addRole(user.asIdentity(), Role.OWNER);
		Task task = new Task(taskType, bucket.getId(), user.asIdentity());
		String commandId = Generator.id();
		Command command = mock(Command.class);

		when(buckets.find(bucket.getId())).thenReturn(bucket);
		when(registry.exists(taskType)).thenReturn(true);
		when(registry.find(taskType)).thenReturn(manager);
		when(manager.execute(task)).thenReturn(command);
		when(dispatcher.dispatch(ArgumentMatchers.any(Command.class))).thenReturn(commandId);

		new TaskRefresher(registry, buckets, dispatcher).refresh(task);
		verify(dispatcher).dispatch(command);
	}

	@Test
	public void testSkipped() {
		User user = new User("tester");
		Bucket bucket = new Bucket();
		Task task = new Task("test", bucket.getId(), user.asIdentity());
		when(registry.exists("test")).thenReturn(true);
		when(registry.find("test")).thenReturn(manager);

		assertSkipped(task); // missing bucket

		when(buckets.find(bucket.getId())).thenReturn(bucket);
		bucket.addRole(user.asIdentity(), Role.VIEWER);
		assertSkipped(task);

		bucket.addRole(user.asIdentity(), Role.OWNER);
		bucket.setArchived(true);
		assertSkipped(task);

		bucket.setArchived(false);
		when(registry.exists("test")).thenReturn(false);
		assertSkipped(task);
	}

	private void assertSkipped(Task task) {
		new TaskRefresher(registry, buckets, dispatcher).refresh(task);
		verifyNoInteractions(manager, dispatcher);
	}

	@Test
	public void testRefreshedTokenIsSavedEvenIfTaskFails() {
		String taskType = "test";
		User user = new User("tester");
		Bucket bucket = new Bucket();
		bucket.addRole(user.asIdentity(), Role.OWNER);
		Task task = new Task(taskType, bucket.getId(), user.asIdentity());
		Command refresh = mock(Command.class);
		OAuthTaskManager oauthManager = mock(OAuthTaskManager.class);

		when(buckets.find(bucket.getId())).thenReturn(bucket);
		when(registry.exists(taskType)).thenReturn(true);
		when(registry.find(taskType)).thenReturn(oauthManager);
		when(oauthManager.refreshToken(task)).thenReturn(refresh);
		when(oauthManager.execute(task)).thenThrow(new InvalidStatusException("https://example.com", 503, ""));

		assertThrows(InvalidStatusException.class, () ->
			new TaskRefresher(registry, buckets, dispatcher).refresh(task)
		);
		InOrder inOrder = inOrder(dispatcher, oauthManager);
		inOrder.verify(dispatcher).dispatch(refresh);
		inOrder.verify(oauthManager).execute(task);
	}

	@Test
	public void testInvalidTokenRecovery() {
		String taskType = "test";
		User user = new User("tester");
		Bucket bucket = new Bucket();
		bucket.addRole(user.asIdentity(), Role.OWNER);
		Task task = new Task(taskType, bucket.getId(), user.asIdentity());
		Command recoveryCommand = mock(Command.class);
		OAuthTaskManager oauthManager = mock(OAuthTaskManager.class);
		OAuthCredentials credentials = mock(OAuthCredentials.class);
		InvalidTokenException invalid = new InvalidTokenException(credentials);
		IncompleteCredentialsException incomplete = new IncompleteCredentialsException(credentials);

		when(buckets.find(bucket.getId())).thenReturn(bucket);
		when(registry.exists(taskType)).thenReturn(true);
		when(registry.find(taskType)).thenReturn(oauthManager);
		when(oauthManager.execute(task)).thenThrow(invalid);
		when(oauthManager.recoverInvalidToken(invalid)).thenReturn(recoveryCommand);
		when(oauthManager.reload(invalid)).thenReturn(credentials).thenThrow(incomplete);

		IncompleteCredentialsException thrown = assertThrows(IncompleteCredentialsException.class, () ->
			new TaskRefresher(registry, buckets, dispatcher).refresh(task)
		);
		assert thrown == incomplete;
		verify(dispatcher).dispatch(recoveryCommand);
	}

	@Test
	public void testRetriesWithTokenReplacedByAnotherTask() {
		User user = new User("tester");
		Bucket bucket = new Bucket();
		bucket.addRole(user.asIdentity(), Role.OWNER);
		Task task = new Task("test", bucket.getId(), user.asIdentity());
		OAuthTaskManager oauthManager = mock(OAuthTaskManager.class);
		OAuthCredentials rejected = new OAuthCredentials("test", user.asIdentity());
		rejected.setToken(new Token("old", ""));
		OAuthCredentials current = new OAuthCredentials("test", user.asIdentity());
		current.setToken(new Token("new", ""));
		Command command = mock(Command.class);

		when(buckets.find(bucket.getId())).thenReturn(bucket);
		when(registry.exists("test")).thenReturn(true);
		when(registry.find("test")).thenReturn(oauthManager);
		when(oauthManager.execute(task)).thenThrow(new InvalidTokenException(rejected)).thenReturn(command);
		when(oauthManager.reload(any())).thenReturn(current);

		new TaskRefresher(registry, buckets, dispatcher).refresh(task);

		verify(dispatcher, only()).dispatch(command);
	}

	@Test
	public void testTasksWithSharedCredentialsRefreshTokenOneAtATime() throws Exception {
		User user = new User("tester");
		Bucket bucket = new Bucket();
		bucket.addRole(user.asIdentity(), Role.OWNER);
		Task sleep = new Task("test-sleep", bucket.getId(), user.asIdentity());
		Task steps = new Task("test-steps", bucket.getId(), user.asIdentity());
		OAuthTaskManager oauthManager = mock(OAuthTaskManager.class);
		CountDownLatch refreshing = new CountDownLatch(1);
		CountDownLatch release = new CountDownLatch(1);
		Command refresh = mock(Command.class);

		when(buckets.find(bucket.getId())).thenReturn(bucket);
		when(registry.exists(any())).thenReturn(true);
		when(registry.find(any())).thenReturn(oauthManager);
		when(oauthManager.getService()).thenReturn("test");
		when(oauthManager.refreshToken(sleep)).thenAnswer(invocation -> {
			refreshing.countDown();
			release.await();
			return refresh;
		});

		TaskRefresher refresher = new TaskRefresher(registry, buckets, dispatcher);
		Thread first = Thread.ofVirtual().start(() -> refresher.refresh(sleep));
		assertTrue(refreshing.await(2, TimeUnit.SECONDS));
		Thread second = Thread.ofVirtual().start(() -> refresher.refresh(steps));
		verify(oauthManager, after(100).never()).refreshToken(steps);
		release.countDown();
		first.join();
		second.join();

		InOrder inOrder = inOrder(dispatcher, oauthManager);
		inOrder.verify(dispatcher).dispatch(refresh);
		inOrder.verify(oauthManager).refreshToken(steps);
	}

	@Test
	public void testNoop() {
		String taskType = "test";
		User user = new User("tester");
		Bucket bucket = new Bucket();
		bucket.addRole(user.asIdentity(), Role.OWNER);
		Task task = new Task(taskType, bucket.getId(), user.asIdentity());

		when(buckets.find(bucket.getId())).thenReturn(bucket);
		when(registry.exists(taskType)).thenReturn(true);
		when(registry.find(taskType)).thenReturn(manager);

		new TaskRefresher(registry, buckets, dispatcher).refresh(task);
		verifyNoInteractions(dispatcher);
	}

	@Test
	public void testAccessRefusedSpan() {
		String taskType = "test";
		User user = new User("tester");
		Bucket bucket = new Bucket();
		bucket.addRole(user.asIdentity(), Role.OWNER);
		Task task = new Task(taskType, bucket.getId(), user.asIdentity());

		when(buckets.find(bucket.getId())).thenReturn(bucket);
		when(registry.exists(taskType)).thenReturn(true);
		when(registry.find(taskType)).thenReturn(manager);
		when(manager.execute(task)).thenThrow(new AccessRefusedException("refused"));

		ISpan parent = mock(ISpan.class);
		ISpan span = mock(ISpan.class);
		when(parent.startChild("task.refresh", taskType)).thenReturn(span);

		TaskRefresher refresher = new TaskRefresher(registry, buckets, dispatcher);
		try (MockedStatic<Sentry> sentry = mockStatic(Sentry.class)) {
			sentry.when(Sentry::getSpan).thenReturn(parent);
			assertThrows(AccessRefusedException.class, () -> refresher.refresh(task));
		}

		verify(span).setStatus(SpanStatus.PERMISSION_DENIED);
		verify(span).setData("task.refusal", "refused");
		verify(span).finish();
	}
}
