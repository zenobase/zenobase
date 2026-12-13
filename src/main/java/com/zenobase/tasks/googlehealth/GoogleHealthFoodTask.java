package com.zenobase.tasks.googlehealth;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.zenobase.models.Identity;
import org.joda.time.DateTimeZone;

public class GoogleHealthFoodTask extends GoogleHealthTaskSupport {

	public static final String TYPE = "google-health-food";

	public GoogleHealthFoodTask(ObjectNode node) {
		super(node);
	}

	public GoogleHealthFoodTask(String bucketId, Identity principal, DateTimeZone timezone, String tag, String marker) {
		super(TYPE, bucketId, principal, timezone, marker);
		setSetting(TAG, tag);
	}

	@Override
	public GoogleHealthFoodTask copy() {
		return copy(getClass());
	}
}
