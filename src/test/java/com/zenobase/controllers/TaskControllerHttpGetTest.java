package com.zenobase.controllers;

import static com.zenobase.testing.ResultAssert.assertThat;
import static org.mockito.Mockito.*;

import com.zenobase.models.Bucket;
import com.zenobase.models.Identity;
import com.zenobase.oauth.Authorization;
import com.zenobase.tasks.Task;
import io.helidon.webclient.http1.Http1ClientResponse;
import org.junit.jupiter.api.Test;

public class TaskControllerHttpGetTest extends TaskControllerTestSupport {

	private final Bucket bucket = new Bucket();
	private final String taskType = "test";
	private final Task task = new Task(taskType, bucket.getId(), user.asIdentity());

	@Test
	public void testGetTask() {
		when(auth.current(any())).thenReturn(new Authorization(user.asIdentity()));
		when(tasks.find(task.getId())).thenReturn(task.copy());
		try (Http1ClientResponse result = call(task.getId())) {
			assertThat(result).hasStatus(200).hasContent(task.toJson());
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
