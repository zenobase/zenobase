package com.zenobase.jobs;

import com.zenobase.repositories.IndexManager;
import io.sentry.MonitorConfig;
import io.sentry.MonitorSchedule;
import jakarta.inject.Inject;
import org.joda.time.LocalTime;
import org.joda.time.Period;

public class SnapshotJob extends Job {

	private final IndexManager manager;

	@Inject
	public SnapshotJob(IndexManager manager) {
		super("snapshot", new LocalTime(1, 0), Period.days(1));
		this.manager = manager;
	}

	/**
	 * Jobs share a thread, so a missed snapshot also reveals that another job is stuck or the scheduler is disabled.
	 */
	@Override
	public MonitorConfig getMonitorConfig() {
		var config = new MonitorConfig(MonitorSchedule.crontab(getBegin().toString("m H") + " * * *"));
		config.setTimezone("UTC");
		config.setCheckinMargin(30L);
		config.setMaxRuntime(30L);
		return config;
	}

	@Override
	public void run() {
		manager.getSnapshotManager().snapshot();
	}
}
