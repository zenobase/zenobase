package com.zenobase.tasks.netatmo;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.google.common.collect.Iterables;
import com.google.common.util.concurrent.RateLimiter;
import com.zenobase.commands.*;
import com.zenobase.models.Event;
import com.zenobase.models.Identity;
import com.zenobase.tasks.Credentials;
import com.zenobase.tasks.ExternalServiceErrors;
import com.zenobase.tasks.OAuthCredentials;
import com.zenobase.tasks.OAuthTaskManager;
import com.zenobase.tasks.RateLimiters;
import com.zenobase.tasks.Task;
import jakarta.inject.Inject;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Stream;
import org.joda.time.DateTime;
import org.joda.time.DateTimeZone;
import org.jspecify.annotations.Nullable;
import org.scribe.model.OAuthRequest;
import org.scribe.model.Response;
import org.scribe.model.Token;
import org.scribe.model.Verb;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class NetatmoTaskManager extends OAuthTaskManager {

	private static final Logger logger = LoggerFactory.getLogger(NetatmoTaskManager.class);

	private static final long WINDOW_SEC_MAX = Duration.ofDays(7).toSeconds();
	private static final long WINDOW_SEC_HOURLY = Duration.ofDays(60).toSeconds();
	private static final long MAX_WINDOW_SEC = Duration.ofDays(365).toSeconds();
	private static final int UPLOAD_DELAY_MIN = 15;
	private static final int MAX_BATCH_EVENTS = 15_000; // ~5 MB of event JSON

	@Inject
	public NetatmoTaskManager(NetatmoCredentialsManager credentialsManager) {
		super(NetatmoTask.TYPE, credentialsManager);
	}

	@Override
	public Task newTask(String bucketId, Identity principal, ObjectNode settings) {
		boolean includeModules = settings.path("modules").booleanValue();
		boolean hourly = settings.path("hourly").booleanValue();
		String marker = formatMarker(parseMarker(settings.path("marker").textValue()));
		return new NetatmoTask(bucketId, principal, includeModules, hourly, marker);
	}

	@Override
	public Command execute(Task task, OAuthCredentials credentials) {
		return execute(task.as(NetatmoTask.class), credentials);
	}

	private Command execute(NetatmoTask task, OAuthCredentials credentials) {
		Token token = credentials.getToken();
		if (credentials.isExpired()) {
			reauthorize(credentials);
		}
		String to = Objects.requireNonNull(formatMarker(endOfRange(task.isHourly())));
		List<Progress> progress = new ArrayList<>();
		for (Device device : getDevices(credentials, task.includeModules())) {
			progress.add(getEvents(task, credentials, device, to));
		}
		@Nullable
		DateTime next = nextStart(progress, task.isHourly());
		List<Event> events = progress
			.stream()
			.flatMap(p -> p.events().stream())
			.filter(event -> Objects.requireNonNull(event.getValue(Event.TIMESTAMP)).isBefore(next))
			.toList();
		return createCommand(task, credentials, events, next, Objects.requireNonNull(token));
	}

	/** The events fetched for one device, and whether they reach all the way to the end of the time range. */
	private record Progress(List<Event> events, boolean complete) {}

	/** No later than where any device stopped early, but past devices that got to the end (e.g. a dead module). */
	private static @Nullable DateTime nextStart(List<Progress> progress, boolean hourly) {
		Optional<DateTime> complete = progress
			.stream()
			.filter(p -> p.complete() && !p.events().isEmpty())
			.map(p -> startAfter(p.events(), hourly))
			.max(Comparator.naturalOrder());
		Optional<DateTime> stopped = progress
			.stream()
			.filter(p -> !p.complete() && !p.events().isEmpty())
			.map(p -> startAfter(p.events(), hourly))
			.min(Comparator.naturalOrder());
		return Stream.of(complete, stopped).flatMap(Optional::stream).min(Comparator.naturalOrder()).orElse(null);
	}

	/** Hourly data ends with the last complete hour, allowing for uploads that arrive a few minutes late. */
	private static DateTime endOfRange(boolean hourly) {
		DateTime now = DateTime.now(DateTimeZone.UTC);
		return hourly ? now.minusMinutes(UPLOAD_DELAY_MIN).hourOfDay().roundFloorCopy() : now.minusMinutes(1);
	}

	static @Nullable DateTime parseMarker(@Nullable String marker) {
		return marker != null ? DateTime.parse(marker) : null;
	}

	static @Nullable String formatMarker(@Nullable DateTime time) {
		return time != null ? Long.toString(time.getMillis() / 1000) : null;
	}

	private Collection<Device> getDevices(OAuthCredentials credentials, boolean includeModules) {
		return new DevicesQuery(credentials).execute(includeModules).getDevices();
	}

	private Progress getEvents(NetatmoTask task, OAuthCredentials credentials, Device device, String to) {
		String startMarker = task.getMarker() != null ? task.getMarker() : formatMarker(device.getCreated());
		if (startMarker == null) {
			return new Progress(List.of(), true);
		}
		MeasurementsQuery request = new MeasurementsQuery(task.getPrincipal(), credentials, device, task.isHourly());
		long fromSec = Long.parseLong(startMarker);
		long toSec = Long.parseLong(to);
		long baseWindowSec = task.isHourly() ? WINDOW_SEC_HOURLY : WINDOW_SEC_MAX;
		long windowSec = baseWindowSec;
		List<Event> events = new ArrayList<>();
		while (events.size() < MAX_BATCH_EVENTS && fromSec < toSec) {
			long windowToSec = Math.min(toSec, fromSec + windowSec);
			List<Event> page;
			try {
				page = request.find(Long.toString(fromSec), Long.toString(windowToSec)).getEvents();
			} catch (RuntimeException e) {
				if (events.isEmpty() || !ExternalServiceErrors.isTransient(e)) {
					throw e;
				}
				logger.warn("Stopping after {} events from {}: {}", events.size(), device.getId(), e.getMessage());
				break;
			}
			events.addAll(page);
			if (page.isEmpty()) {
				fromSec = windowToSec;
				windowSec = Math.min(windowSec * 2, MAX_WINDOW_SEC);
			} else {
				windowSec = baseWindowSec;
				fromSec = page.size() < 1000 ? windowToSec : startAfter(events, task.isHourly()).getMillis() / 1000;
			}
		}
		if (events.size() >= MAX_BATCH_EVENTS) {
			logger.warn("Reached maximum batch size: {} events", events.size());
		}
		return new Progress(events, fromSec >= toSec);
	}

	private class DevicesQuery {

		private final OAuthCredentials credentials;

		public DevicesQuery(OAuthCredentials credentials) {
			this.credentials = credentials;
		}

		public StationsResult execute(boolean includeModules) {
			var request = new OAuthRequest(Verb.GET, "https://api.netatmo.com/api/getstationsdata");
			Response response = send(request, credentials);
			return new StationsResult(parseObject(response), includeModules);
		}
	}

	private class MeasurementsQuery {

		private final RateLimiter rate = RateLimiters.create(4);
		private final Identity principal;
		private final OAuthCredentials credentials;
		private final Device device;
		private final boolean hourly;

		public MeasurementsQuery(Identity principal, OAuthCredentials credentials, Device device, boolean hourly) {
			this.principal = principal;
			this.credentials = credentials;
			this.device = device;
			this.hourly = hourly;
		}

		public MeasurementsResult find(@Nullable String from, String to) {
			var request = new OAuthRequest(Verb.GET, "https://api.netatmo.com/api/getmeasure");
			request.addQuerystringParameter("device_id", device.getId());
			if (device.getModuleId() != null) {
				request.addQuerystringParameter("module_id", device.getModuleId());
			}
			if (from != null) {
				request.addQuerystringParameter("date_begin", from);
			}
			request.addQuerystringParameter("date_end", to);
			request.addQuerystringParameter("limit", "1000");
			request.addQuerystringParameter("scale", hourly ? "1hour" : "max");
			request.addQuerystringParameter("optimize", "false");
			request.addQuerystringParameter(
				"type",
				"Temperature,Pressure,Noise,Humidity,CO2,GustStrength," + (hourly ? "sum_rain" : "Rain")
			);
			rate.acquire();
			Response response = send(request, credentials);
			return new MeasurementsResult(parseObject(response), principal, device, hourly);
		}
	}

	private Command createCommand(
		NetatmoTask task,
		OAuthCredentials credentials,
		List<Event> events,
		@Nullable DateTime next,
		Token expiredToken
	) {
		var command = new CompoundCommand(task.getPrincipal(), "ran netatmo task", "reverted netatmo task");
		command.add(
			UpdateTaskCommand.builder(task)
				.set(Task.COMPLETED, task.getCompleted(), DateTime.now(DateTimeZone.UTC))
				.set(Task.STATUS, task.getStatus(), Task.Status.SUCCESS)
				.set(Task.MARKER, task.getMarker(), next != null ? formatMarker(next) : task.getMarker())
				.set(Task.UNDO, task.getUndoId(), command.getId())
				.build()
		);
		if (!Objects.equals(credentials.getToken(), expiredToken)) {
			command.add(
				UpdateCredentialsCommand.builder(credentials)
					.with(Credentials.CREDENTIALS)
					.set(OAuthCredentials.TOKEN, expiredToken, credentials.getToken())
					.build()
			);
		}
		if (!events.isEmpty()) {
			command.add(new CreateEventsCommand(task.getPrincipal(), task.getBucketId(), events));
		}
		return command;
	}

	private static DateTime startAfter(List<Event> events, boolean hourly) {
		DateTime last = Objects.requireNonNull(
			Objects.requireNonNull(Iterables.getLast(events)).getValue(Event.TIMESTAMP)
		);
		return hourly ? last.plusHours(1) : last.plusSeconds(1);
	}
}
