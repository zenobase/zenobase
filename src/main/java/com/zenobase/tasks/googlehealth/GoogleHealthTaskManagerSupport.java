package com.zenobase.tasks.googlehealth;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.google.common.base.MoreObjects;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.Ordering;
import com.zenobase.commands.Command;
import com.zenobase.commands.CompoundCommand;
import com.zenobase.commands.CreateEventsCommand;
import com.zenobase.commands.UpdateCredentialsCommand;
import com.zenobase.commands.UpdateTaskCommand;
import com.zenobase.json.Nodes;
import com.zenobase.models.Event;
import com.zenobase.tasks.Credentials;
import com.zenobase.tasks.OAuthCredentials;
import com.zenobase.tasks.OAuthTaskManager;
import com.zenobase.tasks.Task;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;
import org.joda.time.DateTime;
import org.joda.time.DateTimeZone;
import org.joda.time.LocalDate;
import org.jspecify.annotations.Nullable;
import org.scribe.model.OAuthRequest;
import org.scribe.model.Token;
import org.scribe.model.Verb;

/**
 * Shared plumbing for Google Health API tasks: token refresh, the list and rollup requests, pagination, and the command
 * that stores events.
 *
 * @see <a href="https://developers.google.com/health/reference/rest/v4/users.dataTypes.dataPoints">dataPoints</a>
 */
abstract class GoogleHealthTaskManagerSupport<T extends GoogleHealthTaskSupport> extends OAuthTaskManager {

	private static final String BASE_URL = "https://health.googleapis.com/v4/users/me/dataTypes/";

	private final Class<T> taskClass;

	protected GoogleHealthTaskManagerSupport(
		String type,
		GoogleHealthCredentialsManager credentialsManager,
		Class<T> taskClass
	) {
		super(type, credentialsManager);
		this.taskClass = taskClass;
	}

	@Override
	public @Nullable Command execute(Task task, OAuthCredentials credentials) {
		Token token = Objects.requireNonNull(credentials.getToken());
		if (credentials.isExpired()) {
			reauthorize(credentials);
		}
		T typed = task.as(taskClass);
		DateTime from = from(typed);
		List<Event> events = new ArrayList<>(createEvents(typed, credentials));
		// Date-granular filters return the marker's whole day again, so drop what an earlier run imported
		events.removeIf(event ->
			getEnd(event)
				.filter(end -> !end.isBefore(from))
				.isEmpty()
		);
		return createCommand(typed, credentials, events, token);
	}

	protected abstract List<Event> createEvents(T task, OAuthCredentials credentials);

	/** Lists data points whose {@code field} is at or after the marker, e.g. {@code weight.sample_time.physical_time}. */
	protected List<Event> listSince(
		OAuthCredentials credentials,
		T task,
		String dataType,
		String field,
		GoogleHealthResultSupport parser
	) {
		return list(credentials, dataType, field + " >= \"" + from(task).withZone(DateTimeZone.UTC) + "\"", parser);
	}

	/** Lists data points whose civil date {@code field} is on or after the marker's date, e.g. daily summaries. */
	protected List<Event> listSinceDate(
		OAuthCredentials credentials,
		T task,
		String dataType,
		String field,
		GoogleHealthResultSupport parser
	) {
		LocalDate date = from(task).withZone(task.getTimezone()).toLocalDate();
		return list(credentials, dataType, field + " >= \"" + date + "\"", parser);
	}

	private List<Event> list(
		OAuthCredentials credentials,
		String dataType,
		String filter,
		GoogleHealthResultSupport parser
	) {
		return paginate(credentials, parser, pageToken -> {
			var request = new OAuthRequest(Verb.GET, BASE_URL + dataType + "/dataPoints");
			request.addQuerystringParameter("filter", filter);
			if (pageToken != null) {
				request.addQuerystringParameter("pageToken", pageToken);
			}
			return request;
		});
	}

	/** Daily totals for each complete civil day from the marker's date until yesterday. */
	protected List<Event> dailyRollUp(
		OAuthCredentials credentials,
		T task,
		String dataType,
		GoogleHealthResultSupport parser
	) {
		LocalDate start = from(task).withZone(task.getTimezone()).toLocalDate();
		LocalDate end = LocalDate.now(task.getTimezone());
		if (!start.isBefore(end)) {
			return List.of();
		}
		ObjectNode range = Nodes.newObject();
		range.set("start", civilDate(start));
		range.set("end", civilDate(end));
		return rollUp(credentials, dataType + "/dataPoints:dailyRollUp", range, null, parser);
	}

	/** Hourly totals for each complete hour from the marker until the start of the current hour. */
	protected List<Event> hourlyRollUp(
		OAuthCredentials credentials,
		T task,
		String dataType,
		GoogleHealthResultSupport parser
	) {
		DateTime start = from(task).withZone(DateTimeZone.UTC).hourOfDay().roundFloorCopy();
		DateTime end = DateTime.now(DateTimeZone.UTC).hourOfDay().roundFloorCopy();
		if (!start.isBefore(end)) {
			return List.of();
		}
		ObjectNode range = Nodes.newObject().put("startTime", start.toString()).put("endTime", end.toString());
		return rollUp(credentials, dataType + "/dataPoints:rollUp", range, "3600s", parser);
	}

	private List<Event> rollUp(
		OAuthCredentials credentials,
		String resource,
		ObjectNode range,
		@Nullable String windowSize,
		GoogleHealthResultSupport parser
	) {
		return paginate(credentials, parser, pageToken -> {
			ObjectNode body = Nodes.newObject();
			body.set("range", range);
			if (windowSize != null) {
				body.put("windowSize", windowSize);
			}
			if (pageToken != null) {
				body.put("pageToken", pageToken);
			}
			var request = new OAuthRequest(Verb.POST, BASE_URL + resource);
			request.addHeader("Content-Type", "application/json");
			request.addPayload(body.toString());
			return request;
		});
	}

	private List<Event> paginate(
		OAuthCredentials credentials,
		GoogleHealthResultSupport parser,
		Function<@Nullable String, OAuthRequest> requestFactory
	) {
		List<Event> events = new ArrayList<>();
		String pageToken = null;
		do {
			ObjectNode page = parseObject(send(requestFactory.apply(pageToken), credentials));
			events.addAll(parser.getEvents(page));
			pageToken = page.path("nextPageToken").textValue();
		} while (pageToken != null && !pageToken.isEmpty());
		return events;
	}

	private static DateTime from(GoogleHealthTaskSupport task) {
		return Objects.requireNonNull(task.getFrom(), "task has no marker");
	}

	private static ObjectNode civilDate(LocalDate date) {
		ObjectNode node = Nodes.newObject();
		node.putObject("date")
			.put("year", date.getYear())
			.put("month", date.getMonthOfYear())
			.put("day", date.getDayOfMonth());
		return node;
	}

	protected static DateTimeZone timezone(ObjectNode settings) {
		return DateTimeZone.forID(MoreObjects.firstNonNull(settings.path("timezone").textValue(), "UTC"));
	}

	protected static String marker(ObjectNode settings, DateTimeZone zone) {
		return DateTime.parse(settings.path("marker").textValue()).withZoneRetainFields(zone).toString();
	}

	protected static String tag(ObjectNode settings, String defaultTag) {
		return MoreObjects.firstNonNull(settings.path("tag").textValue(), defaultTag);
	}

	private Command createCommand(Task task, OAuthCredentials credentials, List<Event> events, Token expiredToken) {
		var command = new CompoundCommand(
			task.getPrincipal(),
			"ran " + getType() + " task",
			"reverted " + getType() + " task"
		);
		command.add(
			UpdateTaskCommand.builder(task)
				.set(Task.COMPLETED, task.getCompleted(), DateTime.now(DateTimeZone.UTC))
				.set(Task.STATUS, task.getStatus(), Task.Status.SUCCESS)
				.set(Task.MARKER, task.getMarker(), events.isEmpty() ? task.getMarker() : getMarker(events))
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

	private static Optional<DateTime> getEnd(Event event) {
		ImmutableList<DateTime> timestamps = event.getValues(Event.TIMESTAMP);
		return timestamps.isEmpty() ? Optional.empty() : Optional.ofNullable(Ordering.natural().max(timestamps));
	}

	private static @Nullable String getMarker(Iterable<Event> events) {
		DateTime latest = null;
		for (Event event : events) {
			DateTime end = getEnd(event).orElse(null);
			if (end != null && (latest == null || end.isAfter(latest))) {
				latest = end;
			}
		}
		return latest != null ? latest.plusMillis(1).toString() : null;
	}
}
