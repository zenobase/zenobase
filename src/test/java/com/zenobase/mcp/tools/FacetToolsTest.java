package com.zenobase.mcp.tools;

import static com.zenobase.mcp.McpTestRequests.AUTH;
import static com.zenobase.mcp.McpTestRequests.parse;
import static com.zenobase.mcp.McpTestRequests.text;
import static com.zenobase.mcp.McpTestRequests.tool;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.zenobase.json.Nodes;
import com.zenobase.mcp.ConsentEnforcer;
import com.zenobase.mcp.ConsentRequiredException;
import com.zenobase.mcp.McpErrors;
import com.zenobase.models.Bucket;
import com.zenobase.oauth.Authorization;
import com.zenobase.repositories.EventRepository;
import com.zenobase.search.Search;
import io.helidon.extensions.mcp.server.McpException;
import io.helidon.extensions.mcp.server.McpTool;
import io.helidon.extensions.mcp.server.McpToolResult;
import jakarta.json.JsonObject;
import jakarta.json.JsonString;
import java.util.List;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.Test;

/** The five facet tools (as registered, with {@link McpErrors}) against a mocked repository and enforcer. */
public class FacetToolsTest {

	private final EventRepository events = mock(EventRepository.class);
	private final ConsentEnforcer enforcer = mock(ConsentEnforcer.class);

	private final McpTool eventsTool = McpErrors.guarded(new EventsTool(events, enforcer));
	private final McpTool histogramTool = McpErrors.guarded(new HistogramTool(events, enforcer));
	private final McpTool statsTool = McpErrors.guarded(new StatsTool(events, enforcer));
	private final McpTool termsTool = McpErrors.guarded(new TermsTool(events, enforcer));
	private final McpTool timelineTool = McpErrors.guarded(new TimelineTool(events, enforcer));

	public FacetToolsTest() {
		when(enforcer.requireRead(any(Authorization.class), eq("b1"))).thenReturn(new Bucket("b1"));
		when(events.find(eq("b1"), any(Search.class))).thenReturn(Nodes.newObject("total", 7));
	}

	@Test
	public void testHappyPaths() {
		assertResult(eventsTool.tool(tool(AUTH, "{\"bucket_id\":\"b1\",\"limit\":9999,\"offset\":-10}")));
		assertResult(termsTool.tool(tool(AUTH, "{\"bucket_id\":\"b1\",\"field\":\"tag\",\"limit\":999}")));
		assertResult(statsTool.tool(tool(AUTH, "{\"bucket_id\":\"b1\",\"field\":\"weight\"}")));
		assertResult(histogramTool.tool(tool(AUTH, "{\"bucket_id\":\"b1\",\"field\":\"weight\",\"interval\":\"10\"}")));
		assertResult(timelineTool.tool(tool(AUTH, "{\"bucket_id\":\"b1\"}")));
	}

	@Test
	public void testConsentRequiredBecomesErrorResult() {
		when(enforcer.requireRead(AUTH, "b2")).thenThrow(
			new ConsentRequiredException("No access. Consent URL: https://x")
		);
		McpToolResult result = eventsTool.tool(tool(AUTH, "{\"bucket_id\":\"b2\"}"));
		assertThat(result.error()).isTrue();
		assertThat(text(result)).contains("Consent URL: https://x");
		verify(events, never()).find(eq("b2"), any(Search.class));
	}

	@Test
	public void testMissingRequiredParametersRejected() {
		assertInvalid(() -> eventsTool.tool(tool(AUTH, "{}")), "bucket_id");
		assertInvalid(() -> statsTool.tool(tool(AUTH, "{\"bucket_id\":\"b1\"}")), "field");
		assertInvalid(() -> termsTool.tool(tool(AUTH, "{\"bucket_id\":\"b1\"}")), "field");
		assertInvalid(() -> histogramTool.tool(tool(AUTH, "{\"bucket_id\":\"b1\",\"field\":\"weight\"}")), "interval");
	}

	@Test
	public void testMalformedParametersRejected() {
		assertInvalid(() -> eventsTool.tool(tool(AUTH, "{\"bucket_id\":\" \"}")), "bucket_id");
		assertInvalid(() -> eventsTool.tool(tool(AUTH, "{\"bucket_id\":42}")), "bucket_id");
		assertInvalid(() -> eventsTool.tool(tool(AUTH, "{\"bucket_id\":\"b1\",\"limit\":\"ten\"}")), "limit");
		assertInvalid(() -> eventsTool.tool(tool(AUTH, "{\"bucket_id\":\"b1\",\"limit\":12.7}")), "limit");
	}

	@Test
	public void testInvalidConstraintFieldWrappedAsInvalidParams() {
		String constraints = ",\"constraints\":[{\"field\":\"no_such_field\",\"op\":\"eq\",\"value\":\"x\"}]";
		assertInvalid(() -> eventsTool.tool(tool(AUTH, "{\"bucket_id\":\"b1\"" + constraints + "}")), "Invalid query");
	}

	@Test
	public void testUnexpectedFailureHidden() {
		when(events.find(eq("b1"), any(Search.class))).thenThrow(new IllegalStateException("index missing"));
		assertThatThrownBy(() -> eventsTool.tool(tool(AUTH, "{\"bucket_id\":\"b1\"}")))
			.isInstanceOf(McpException.class)
			.hasMessage("Internal error");
	}

	@Test
	public void testInputSchemas() {
		JsonObject events = parse(eventsTool.schema());
		assertThat(events.getJsonObject("properties").keySet()).contains("bucket_id", "constraints", "limit");
		assertThat(required(events)).containsExactly("bucket_id");
		assertThat(required(parse(statsTool.schema()))).containsExactlyInAnyOrder("bucket_id", "field");
		assertThat(required(parse(termsTool.schema()))).containsExactlyInAnyOrder("bucket_id", "field");
		assertThat(required(parse(histogramTool.schema()))).containsExactlyInAnyOrder("bucket_id", "field", "interval");
		JsonObject timeline = parse(timelineTool.schema());
		assertThat(required(timeline)).containsExactly("bucket_id");
		assertThat(
			timeline
				.getJsonObject("properties")
				.getJsonObject("interval")
				.getJsonArray("enum")
				.getValuesAs(JsonString::getString)
		).contains("day", "month", "year");
		JsonObject constraint = events.getJsonObject("properties").getJsonObject("constraints").getJsonObject("items");
		assertThat(required(constraint)).containsExactly("field", "op", "value");
	}

	private static List<String> required(JsonObject schema) {
		return schema.getJsonArray("required").getValuesAs(JsonString::getString);
	}

	private static void assertResult(McpToolResult result) {
		assertThat(result.error()).isFalse();
		assertThat(text(result)).isEqualTo("{\"total\":7}");
	}

	private static void assertInvalid(ThrowingCallable call, String message) {
		assertThatThrownBy(call).isInstanceOf(McpException.class).hasMessageContaining(message);
	}
}
