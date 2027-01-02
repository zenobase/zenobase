package com.zenobase.controllers;

import static com.zenobase.testing.ResultAssert.assertThat;
import static org.mockito.Mockito.*;

import com.zenobase.json.Nodes;
import com.zenobase.models.Bucket;
import com.zenobase.models.Identity;
import com.zenobase.oauth.Authorization;
import com.zenobase.services.QuotaException;
import com.zenobase.tasks.AccessRefusedException;
import com.zenobase.tasks.IncompleteCredentialsException;
import com.zenobase.tasks.InvalidStatusException;
import com.zenobase.tasks.MissingCredentialsException;
import com.zenobase.tasks.OAuthCredentials;
import com.zenobase.tasks.Task;
import io.helidon.webclient.http1.Http1ClientResponse;
import java.util.stream.Stream;
import org.joda.time.DateTime;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

public class TaskControllerHttpGetTest extends TaskControllerTestSupport {

	private final Bucket bucket = new Bucket();
	private final String taskType = "test";
	private final Task task = new Task(taskType, bucket.getId(), user.asIdentity());

	@Test
	public void testGetTask() {
		task.setCompleted(DateTime.now());
		when(auth.current(any())).thenReturn(new Authorization(user.asIdentity()));
		when(tasks.find(task.getId())).thenReturn(task.copy());
		try (Http1ClientResponse result = call(task.getId())) {
			assertThat(result).hasStatus(200).hasContent(task.toJson());
			verifyNoInteractions(refresher);
		}
	}

	@Test
	public void testGetStaleTask() {
		when(auth.current(any())).thenReturn(new Authorization(user.asIdentity()));
		when(tasks.find(task.getId())).thenReturn(task.copy());
		try (Http1ClientResponse result = call(task.getId())) {
			assertThat(result).hasStatus(200).hasContent(task.toJson());
			verify(refresher).refresh(task);
		}
	}

	@Test
	public void testGetStaleTaskInReadOnlyMode() {
		bus.setReadOnly(true);
		when(auth.current(any())).thenReturn(new Authorization(user.asIdentity()));
		when(tasks.find(task.getId())).thenReturn(task.copy());
		try (Http1ClientResponse result = call(task.getId())) {
			assertThat(result).hasStatus(200).hasContent(task.toJson());
			verifyNoInteractions(refresher);
		}
	}

	@Test
	public void testGetStaleTaskOnArchivedBucket() {
		bucket.setArchived(true);
		when(auth.current(any())).thenReturn(new Authorization(user.asIdentity()));
		when(tasks.find(task.getId())).thenReturn(task.copy());
		when(buckets.find(bucket.getId())).thenReturn(bucket);
		try (Http1ClientResponse result = call(task.getId())) {
			assertThat(result).hasStatus(200).hasContent(task.toJson());
			verifyNoInteractions(refresher);
		}
	}

	@Test
	public void testGetStaleTaskWithMissingCredentials() {
		when(auth.current(any())).thenReturn(new Authorization(user.asIdentity()));
		when(tasks.find(task.getId())).thenReturn(task.copy());
		doThrow(new MissingCredentialsException("test")).when(refresher).refresh(any(Task.class));
		try (Http1ClientResponse result = call(task.getId())) {
			assertThat(result).hasStatus(200).hasContent(task.toJson());
			assertThat(result).hasHeader("X-Credentials", "test");
			verify(refresher).refresh(task);
		}
	}

	@Test
	public void testGetStaleTaskWithIncompleteCredentials() {
		when(auth.current(any())).thenReturn(new Authorization(user.asIdentity()));
		when(tasks.find(task.getId())).thenReturn(task.copy());
		OAuthCredentials credentials = new OAuthCredentials("test", user.asIdentity());
		credentials.setAuthorizationUrl("http://localhost/authorize");
		doThrow(new IncompleteCredentialsException(credentials)).when(refresher).refresh(any(Task.class));
		try (Http1ClientResponse result = call(task.getId())) {
			assertThat(result).hasStatus(200).hasContent(task.toJson());
			assertThat(result).hasHeader("Link", "<" + credentials.getAuthorizationUrl() + ">");
			verify(refresher).refresh(task);
		}
	}

	@Test
	public void testGetStaleTaskWithAccessRefused() {
		when(auth.current(any())).thenReturn(new Authorization(user.asIdentity()));
		when(tasks.find(task.getId())).thenReturn(task.copy());
		doThrow(new AccessRefusedException("refused")).when(refresher).refresh(any(Task.class));
		try (Http1ClientResponse result = call(task.getId())) {
			assertThat(result).hasStatus(424).hasContent(Nodes.newObject("message", "refused"));
		}
	}

	static Stream<Arguments> failures() {
		return Stream.of(
			Arguments.of(new RuntimeException(), 500),
			Arguments.of(new InvalidStatusException("https://example.com", 503, ""), 503),
			Arguments.of(new QuotaException(1, 2), 403)
		);
	}

	@ParameterizedTest
	@MethodSource("failures")
	public void testGetStaleTaskFailedRefresh(Throwable failure, int status) {
		when(auth.current(any())).thenReturn(new Authorization(user.asIdentity()));
		when(tasks.find(task.getId())).thenReturn(task.copy());
		doThrow(failure).when(refresher).refresh(any(Task.class));
		try (Http1ClientResponse result = call(task.getId())) {
			assertThat(result).hasStatus(status);
		}
	}

	@Test
	public void testGetTaskNotFound() {
		when(auth.current(any())).thenReturn(new Authorization(user.asIdentity()));
		try (Http1ClientResponse result = call(task.getId())) {
			assertThat(result).hasStatus(404);
		}
	}

	@Test
	public void testGetTaskUnauthorized() {
		try (Http1ClientResponse result = call(task.getId())) {
			assertThat(result).hasStatus(401);
		}
	}

	@Test
	public void testGetTaskForbidden() {
		when(auth.current(any())).thenReturn(new Authorization(new Identity()));
		when(tasks.find(task.getId())).thenReturn(task);
		try (Http1ClientResponse result = call(task.getId())) {
			assertThat(result).hasStatus(403);
		}
	}

	@Test
	public void testGetTaskAsScopedSuperuser() {
		Identity superuser = new Identity();
		when(auth.current(any())).thenReturn(new Authorization(superuser, null, "read"));
		when(tasks.find(task.getId())).thenReturn(task);
		when(users.isSuperuser(superuser)).thenReturn(true);
		try (Http1ClientResponse result = call(task.getId())) {
			assertThat(result).hasStatus(403);
		}
	}

	private Http1ClientResponse call(String taskId) {
		return client.get("/tasks/" + taskId).request();
	}
}
