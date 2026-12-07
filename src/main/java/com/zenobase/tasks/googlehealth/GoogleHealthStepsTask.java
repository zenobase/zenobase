package com.zenobase.tasks.googlehealth;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.zenobase.json.BooleanField;
import com.zenobase.models.Identity;
import org.joda.time.DateTimeZone;

public class GoogleHealthStepsTask extends GoogleHealthTaskSupport {

	public static final String TYPE = "google-health-steps";
	public static final BooleanField HOURLY = new BooleanField("hourly");

	public GoogleHealthStepsTask(ObjectNode node) {
		super(node);
	}

	public GoogleHealthStepsTask(
		String bucketId,
		Identity principal,
		DateTimeZone timezone,
		String tag,
		boolean hourly,
		String marker
	) {
		super(TYPE, bucketId, principal, timezone, marker);
		setSetting(TAG, tag);
		setSetting(HOURLY, hourly);
	}

	public boolean isHourly() {
		Boolean value = getSetting(HOURLY);
		return value != null && value;
	}

	@Override
	public GoogleHealthStepsTask copy() {
		return copy(getClass());
	}
}
