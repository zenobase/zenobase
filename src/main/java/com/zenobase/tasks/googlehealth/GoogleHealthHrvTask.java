package com.zenobase.tasks.googlehealth;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.zenobase.models.Identity;
import org.joda.time.DateTimeZone;

public class GoogleHealthHrvTask extends GoogleHealthTaskSupport {

	public static final String TYPE = "google-health-hrv";

	public GoogleHealthHrvTask(ObjectNode node) {
		super(node);
	}

	public GoogleHealthHrvTask(String bucketId, Identity principal, DateTimeZone timezone, String tag, String marker) {
		super(TYPE, bucketId, principal, timezone, marker);
		setSetting(TAG, tag);
	}

	@Override
	public GoogleHealthHrvTask copy() {
		return copy(getClass());
	}
}
