package com.zenobase.tasks.googlehealth;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.zenobase.models.Identity;
import org.joda.time.DateTimeZone;

public class GoogleHealthSpo2Task extends GoogleHealthTaskSupport {

	public static final String TYPE = "google-health-spo2";

	public GoogleHealthSpo2Task(ObjectNode node) {
		super(node);
	}

	public GoogleHealthSpo2Task(String bucketId, Identity principal, DateTimeZone timezone, String tag, String marker) {
		super(TYPE, bucketId, principal, timezone, marker);
		setSetting(TAG, tag);
	}

	@Override
	public GoogleHealthSpo2Task copy() {
		return copy(getClass());
	}
}
