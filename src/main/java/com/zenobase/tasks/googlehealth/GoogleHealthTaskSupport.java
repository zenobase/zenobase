package com.zenobase.tasks.googlehealth;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.zenobase.json.TokenField;
import com.zenobase.models.Identity;
import com.zenobase.tasks.Task;
import org.joda.time.DateTime;
import org.joda.time.DateTimeZone;
import org.joda.time.format.ISODateTimeFormat;
import org.jspecify.annotations.Nullable;

abstract class GoogleHealthTaskSupport extends Task {

	public static final TokenField TIMEZONE = new TokenField("timezone");
	public static final TokenField TAG = new TokenField("tag");

	protected GoogleHealthTaskSupport(ObjectNode node) {
		super(node);
	}

	protected GoogleHealthTaskSupport(
		String type,
		String bucketId,
		Identity principal,
		DateTimeZone timezone,
		String marker
	) {
		super(type, bucketId, principal);
		setSetting(TIMEZONE, timezone.getID());
		setMarker(marker);
	}

	public DateTimeZone getTimezone() {
		String value = getSetting(TIMEZONE);
		return value != null ? DateTimeZone.forID(value) : DateTimeZone.UTC;
	}

	public @Nullable String getTag() {
		return getSetting(TAG);
	}

	public @Nullable DateTime getFrom() {
		String marker = getMarker();
		return marker != null ? DateTime.parse(marker, ISODateTimeFormat.dateTime().withOffsetParsed()) : null;
	}
}
