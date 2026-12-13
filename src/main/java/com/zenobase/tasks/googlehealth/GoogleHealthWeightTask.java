package com.zenobase.tasks.googlehealth;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.zenobase.json.BooleanField;
import com.zenobase.models.Identity;
import java.util.Objects;
import org.joda.time.DateTimeZone;

public class GoogleHealthWeightTask extends GoogleHealthTaskSupport {

	public static final String TYPE = "google-health-weight";
	public static final BooleanField METRIC = new BooleanField("metric");

	public GoogleHealthWeightTask(ObjectNode node) {
		super(node);
	}

	public GoogleHealthWeightTask(
		String bucketId,
		Identity principal,
		DateTimeZone timezone,
		boolean metric,
		String tag,
		String marker
	) {
		super(TYPE, bucketId, principal, timezone, marker);
		setSetting(METRIC, metric);
		setSetting(TAG, tag);
	}

	public boolean isMetric() {
		return Objects.requireNonNull(getSetting(METRIC));
	}

	@Override
	public GoogleHealthWeightTask copy() {
		return copy(getClass());
	}
}
