package com.zenobase.filters;

import static org.junit.jupiter.api.Assertions.assertEquals;

import io.helidon.http.Method;
import io.helidon.webserver.http.HttpRouting;
import io.sentry.SpanStatus;
import org.junit.jupiter.api.Test;

public class TracingFilterTest extends FilterTestSupport {

	@Override
	protected void configureFilters(HttpRouting.Builder routing) {
		routing.addFilter(new TracingFilter());
	}

	@Override
	protected void configureRoutes(HttpRouting.Builder routing) {
		super.configureRoutes(routing);
		routing.route(Method.OPTIONS, "/ping", (req, res) -> res.send());
	}

	@Test
	public void test() {
		ping();
	}

	@Test
	public void testSpanStatus() {
		assertEquals(SpanStatus.FAILED_PRECONDITION, TracingFilter.spanStatus(424));
		assertEquals(SpanStatus.NOT_FOUND, TracingFilter.spanStatus(404));
	}
}
