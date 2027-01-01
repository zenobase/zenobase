package com.zenobase.jobs;

import com.fasterxml.jackson.databind.JsonNode;
import com.zenobase.json.Nodes;
import io.sentry.MonitorConfig;
import org.joda.time.LocalTime;
import org.joda.time.Period;
import org.jspecify.annotations.Nullable;

public abstract class Job {

	private final String label;
	private final LocalTime begin;
	private final Period period;

	public Job(String label, LocalTime begin, Period period) {
		this.label = label;
		this.begin = begin;
		this.period = period;
	}

	public String getLabel() {
		return label;
	}

	public LocalTime getBegin() {
		return begin;
	}

	public Period getPeriod() {
		return period;
	}

	/**
	 * If set, runs are reported to a Sentry cron monitor that uses the label as its slug.
	 */
	public @Nullable MonitorConfig getMonitorConfig() {
		return null;
	}

	public abstract void run();

	public JsonNode toJson() {
		return Nodes.newObject()
			.put("label", label)
			.put("begin", begin.toString("HH:mm"))
			.put("period", period.toString());
	}
}
