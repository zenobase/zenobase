package com.zenobase.tasks.googlehealth;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.zenobase.models.Identity;
import org.joda.time.DateTimeZone;

public class GoogleHealthSleepTask extends GoogleHealthTaskSupport {

	public static final String TYPE = "google-health-sleep";

	public GoogleHealthSleepTask(ObjectNode node) {
		super(node);
	}

	public GoogleHealthSleepTask(
		String bucketId,
		Identity principal,
		DateTimeZone timezone,
		String tag,
		String marker
	) {
		super(TYPE, bucketId, principal, timezone, marker);
		setSetting(TAG, tag);
	}

	@Override
	public GoogleHealthSleepTask copy() {
		return copy(getClass());
	}
}
