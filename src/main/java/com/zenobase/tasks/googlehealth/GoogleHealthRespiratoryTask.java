package com.zenobase.tasks.googlehealth;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.zenobase.models.Identity;
import org.joda.time.DateTimeZone;

public class GoogleHealthRespiratoryTask extends GoogleHealthTaskSupport {

	public static final String TYPE = "google-health-respiratory";

	public GoogleHealthRespiratoryTask(ObjectNode node) {
		super(node);
	}

	public GoogleHealthRespiratoryTask(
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
	public GoogleHealthRespiratoryTask copy() {
		return copy(getClass());
	}
}
