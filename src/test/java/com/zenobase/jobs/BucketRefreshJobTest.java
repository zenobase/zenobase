package com.zenobase.jobs;

import static com.zenobase.testing.CallbackAnswer.doCallback;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

import com.zenobase.common.DefaultPartialList;
import com.zenobase.models.Bucket;
import com.zenobase.models.Identity;
import com.zenobase.models.Role;
import com.zenobase.models.User;
import com.zenobase.queries.TaskQuery;
import com.zenobase.queries.UserQuery;
import com.zenobase.repositories.BucketRepository;
import com.zenobase.repositories.TaskRepository;
import com.zenobase.repositories.UserRepository;
import com.zenobase.tasks.Refresh;
import com.zenobase.tasks.Task;
import com.zenobase.tasks.TaskQueue;
import java.util.List;
import org.junit.jupiter.api.Test;

public class BucketRefreshJobTest {

	private final BucketRepository buckets = mock(BucketRepository.class);
	private final UserRepository users = mock(UserRepository.class);
	private final TaskRepository tasks = mock(TaskRepository.class);
	private final TaskQueue queue = mock(TaskQueue.class);
	private final BucketRefreshJob job = new BucketRefreshJob(buckets, users, tasks, queue);

	@Test
	public void test() {
		var owner = new User("alice");
		owner.setQuota(100);
		var bucket = new Bucket("bucket-1");
		bucket.addRole(owner.asIdentity(), Role.OWNER);
		var task = new Task("foo", bucket.getId(), owner.asIdentity());

		doCallback(bucket).when(buckets).find(any(), any());
		doCallback(owner).when(users).find(eq(new UserQuery().hasQuota()), any());
		when(tasks.find(eq(new TaskQuery().bucketEqualTo(bucket.getId())), any(), eq(0), eq(100))).thenReturn(
			DefaultPartialList.of(List.of(task), 1)
		);

		job.run();

		verify(queue).enqueue(task, Refresh.Priority.BACKGROUND);
		verify(users, never()).find(any(Identity.class));
	}

	@Test
	public void testOwnerWithoutQuota() {
		var bucket = new Bucket("bucket-1");
		bucket.addRole(new User("alice").asIdentity(), Role.OWNER);

		doCallback(bucket).when(buckets).find(any(), any());

		job.run();

		verify(tasks, never()).find(any(TaskQuery.class), any(), eq(0), eq(100));
		verifyNoInteractions(queue);
	}

	@Test
	public void testFailureToFindTasksDoesNotStopOtherBuckets() {
		var owner = new User("alice");
		owner.setQuota(100);
		var failing = new Bucket("bucket-1");
		failing.addRole(owner.asIdentity(), Role.OWNER);
		var healthy = new Bucket("bucket-2");
		healthy.addRole(owner.asIdentity(), Role.OWNER);
		var healthyTask = new Task("foo", healthy.getId(), owner.asIdentity());

		doCallback(failing, healthy).when(buckets).find(any(), any());
		doCallback(owner).when(users).find(eq(new UserQuery().hasQuota()), any());
		when(tasks.find(eq(new TaskQuery().bucketEqualTo(failing.getId())), any(), eq(0), eq(100))).thenThrow(
			new RuntimeException("boom")
		);
		when(tasks.find(eq(new TaskQuery().bucketEqualTo(healthy.getId())), any(), eq(0), eq(100))).thenReturn(
			DefaultPartialList.of(List.of(healthyTask), 1)
		);

		job.run();

		verify(queue).enqueue(healthyTask, Refresh.Priority.BACKGROUND);
	}
}
