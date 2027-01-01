package com.zenobase.jobs;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.zenobase.json.Nodes;
import com.zenobase.services.Bus;
import io.sentry.Hint;
import io.sentry.MonitorConfig;
import io.sentry.MonitorSchedule;
import io.sentry.Sentry;
import io.sentry.SentryEnvelope;
import io.sentry.SentryItemType;
import io.sentry.transport.ITransport;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import org.joda.time.DateTime;
import org.joda.time.DateTimeUtils;
import org.joda.time.LocalTime;
import org.joda.time.Period;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;

public class SchedulerTest {

	private final Bus bus = mock(Bus.class);
	private final ScheduledExecutorService executor = mock(ScheduledExecutorService.class);

	@BeforeEach
	public void freezeClock() {
		DateTimeUtils.setCurrentMillisFixed(DateTime.parse("2014-12-13T17:50:00Z").getMillis());
	}

	@AfterEach
	public void resetClock() {
		DateTimeUtils.setCurrentMillisSystem();
	}

	// Clock frozen at 17:50:00 UTC.
	@ParameterizedTest
	@CsvSource({
		"00:00, PT5M,  PT0S,  PT5M",
		"00:01, PT5M,  PT1M,  PT5M",
		"18:00, PT12H, PT10M, PT12H",
		"17:50, P1D,   PT0S,  P1D",
	})
	public void testInitialDelayAndPeriod(
		String begin,
		String period,
		String expectedInitialDelay,
		String expectedPeriod
	) {
		new Scheduler(bus, Set.of(new FakeJob(LocalTime.parse(begin), Period.parse(period))), executor).start();
		verify(executor).scheduleAtFixedRate(
			any(Runnable.class),
			eq(Period.parse(expectedInitialDelay).toStandardDuration().getMillis()),
			eq(Period.parse(expectedPeriod).toStandardDuration().getMillis()),
			eq(TimeUnit.MILLISECONDS)
		);
	}

	@Test
	public void testScheduledRunnableInvokesJob() {
		var job = new FakeJob();
		captureScheduledRunnable(job).run();
		assertThat(job.ran).isTrue();
	}

	@Test
	public void testScheduledRunnableSkipsWhenReadOnly() {
		var job = new FakeJob();
		when(bus.isReadOnly()).thenReturn(true);
		captureScheduledRunnable(job).run();
		assertThat(job.ran).isFalse();
	}

	@Test
	public void testScheduledRunnableSkipsWhenSchedulerDisabled() {
		var job = new FakeJob();
		when(bus.isSchedulerDisabled()).thenReturn(true);
		captureScheduledRunnable(job).run();
		assertThat(job.ran).isFalse();
	}

	@ParameterizedTest
	@ValueSource(classes = { RuntimeException.class, StackOverflowError.class, InterruptedException.class })
	public void testScheduledRunnableSwallowsJobThrowables(Class<? extends Throwable> type) {
		var throwing = mock(Job.class);
		when(throwing.getLabel()).thenReturn("throwing");
		when(throwing.getBegin()).thenReturn(new LocalTime(2, 0));
		when(throwing.getPeriod()).thenReturn(Period.hours(6));
		doAnswer(invocation -> {
			throw type.getDeclaredConstructor().newInstance();
		})
			.when(throwing)
			.run();

		var runnable = captureScheduledRunnable(throwing);
		runnable.run();
		runnable.run();
		verify(throwing, times(2)).run();
		assertThat(Thread.interrupted()).isEqualTo(type == InterruptedException.class);
	}

	@Test
	public void testMonitoredJobChecksIn() throws Exception {
		var checkIns = captureCheckIns(mockMonitoredJob());
		assertThat(checkIns)
			.extracting(c -> c.path("status").asText())
			.containsExactly("in_progress", "ok");
		assertThat(checkIns)
			.extracting(c -> c.path("monitor_slug").asText())
			.containsOnly("monitored");
		assertThat(checkIns.getFirst().at("/monitor_config/schedule/value").asText()).isEqualTo("0 1 * * *");
	}

	@Test
	public void testMonitoredJobChecksInFailure() throws Exception {
		var job = mockMonitoredJob();
		doThrow(RuntimeException.class).when(job).run();
		assertThat(captureCheckIns(job))
			.extracting(c -> c.path("status").asText())
			.containsExactly("in_progress", "error");
	}

	@Test
	public void testMonitoredJobDoesNotCheckInWhenSkipped() throws Exception {
		when(bus.isSchedulerDisabled()).thenReturn(true);
		assertThat(captureCheckIns(mockMonitoredJob())).isEmpty();
	}

	@Test
	public void testUnmonitoredJobDoesNotCheckIn() throws Exception {
		assertThat(captureCheckIns(new FakeJob())).isEmpty();
	}

	@Test
	public void testCloseShutsDownExecutor() {
		new Scheduler(bus, Set.of(), executor).close();
		verify(executor).shutdownNow();
	}

	private static Job mockMonitoredJob() {
		var job = mock(Job.class);
		when(job.getLabel()).thenReturn("monitored");
		when(job.getBegin()).thenReturn(new LocalTime(1, 0));
		when(job.getPeriod()).thenReturn(Period.days(1));
		when(job.getMonitorConfig()).thenReturn(new MonitorConfig(MonitorSchedule.crontab("0 1 * * *")));
		return job;
	}

	private List<JsonNode> captureCheckIns(Job job) throws Exception {
		var transport = mock(ITransport.class);
		Sentry.init(options -> {
			options.setDsn("https://key@localhost/1");
			options.setTransportFactory((o, requestDetails) -> transport);
		});
		try {
			captureScheduledRunnable(job).run();
		} finally {
			Sentry.close();
		}
		var envelopes = ArgumentCaptor.forClass(SentryEnvelope.class);
		verify(transport, atLeast(0)).send(envelopes.capture(), any(Hint.class));
		List<JsonNode> checkIns = new ArrayList<>();
		for (var envelope : envelopes.getAllValues()) {
			for (var item : envelope.getItems()) {
				if (item.getHeader().getType() == SentryItemType.CheckIn) {
					checkIns.add(Nodes.MAPPER.readTree(item.getData()));
				}
			}
		}
		return checkIns;
	}

	private Runnable captureScheduledRunnable(Job job) {
		var scheduler = new Scheduler(bus, Set.of(job), executor);
		scheduler.start();
		var captor = ArgumentCaptor.forClass(Runnable.class);
		verify(executor).scheduleAtFixedRate(captor.capture(), anyLong(), anyLong(), eq(TimeUnit.MILLISECONDS));
		return captor.getValue();
	}

	private static class FakeJob extends Job {

		boolean ran;

		FakeJob() {
			this(new LocalTime(2, 0), Period.hours(6));
		}

		FakeJob(LocalTime begin, Period period) {
			super("fake", begin, period);
		}

		@Override
		public void run() {
			ran = true;
		}
	}
}
