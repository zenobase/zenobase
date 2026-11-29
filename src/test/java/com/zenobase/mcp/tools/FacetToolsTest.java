package com.zenobase.mcp.tools;

import static com.zenobase.mcp.McpTestRequests.parse;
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
import com.zenobase.models.Bucket;
import com.zenobase.models.Identity;
import com.zenobase.oauth.Authorization;
import com.zenobase.repositories.EventRepository;
import com.zenobase.search.Search;
import io.helidon.extensions.mcp.server.McpException;
import io.helidon.extensions.mcp.server.McpToolResult;
import jakarta.json.JsonObject;
import jakarta.json.JsonString;
import java.util.List;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.Test;

/** The five facet tools against a mocked repository and enforcer, through the real parameter and schema helpers. */
public class FacetToolsTest {

	private final Authorization auth = new Authorization(new Identity("user-1"), new Identity("client-1"), "external");

	private final EventRepository events = mock(EventRepository.class);
	private final ConsentEnforcer enforcer = mock(ConsentEnforcer.class);

	private final EventsTool eventsTool = new EventsTool(events, enforcer);
	private final HistogramTool histogramTool = new HistogramTool(events, enforcer);
	private final StatsTool statsTool = new StatsTool(events, enforcer);
	private final TermsTool termsTool = new TermsTool(events, enforcer);
	private final TimelineTool timelineTool = new TimelineTool(events, enforcer);

	public FacetToolsTest() {
		when(enforcer.requireRead(any(Authorization.class), eq("b1"))).thenReturn(new Bucket("b1"));
		when(events.find(eq("b1"), any(Search.class))).thenReturn(Nodes.newObject("total", 7));
	}

	@Test
	public void testHappyPaths() {
		assertResult(eventsTool.tool(tool(auth, "{\"bucket_id\":\"b1\",\"limit\":25}")));
		assertResult(termsTool.tool(tool(auth, "{\"bucket_id\":\"b1\",\"field\":\"tag\",\"limit\":999}")));
		assertResult(statsTool.tool(tool(auth, "{\"bucket_id\":\"b1\",\"field\":\"weight\"}")));
		assertResult(histogramTool.tool(tool(auth, "{\"bucket_id\":\"b1\",\"field\":\"weight\",\"interval\":\"10\"}")));
		assertResult(timelineTool.tool(tool(auth, "{\"bucket_id\":\"b1\"}")));
	}

	@Test
	public void testEventsClampsOutOfRangeLimitAndOffset() {
		assertResult(eventsTool.tool(tool(auth, "{\"bucket_id\":\"b1\",\"limit\":9999,\"offset\":-10}")));
	}

	@Test
	public void testConsentRequiredBecomesErrorResult() {
		when(enforcer.requireRead(auth, "b2")).thenThrow(
			new ConsentRequiredException("No access. Consent URL: https://x")
		);
		McpToolResult result = eventsTool.tool(tool(auth, "{\"bucket_id\":\"b2\"}"));
		assertThat(result.error()).isTrue();
		assertThat(result.textContents().getFirst().text()).contains("Consent URL: https://x");
		verify(events, never()).find(eq("b2"), any(Search.class));
	}

	@Test
	public void testMissingRequiredParametersRejected() {
		assertInvalid(() -> eventsTool.tool(tool(auth, "{}")), "bucket_id");
		assertInvalid(() -> statsTool.tool(tool(auth, "{\"bucket_id\":\"b1\"}")), "field");
		assertInvalid(() -> termsTool.tool(tool(auth, "{\"bucket_id\":\"b1\"}")), "field");
		assertInvalid(() -> histogramTool.tool(tool(auth, "{\"bucket_id\":\"b1\",\"field\":\"weight\"}")), "interval");
	}

	@Test
	public void testMalformedParametersRejected() {
		assertInvalid(() -> eventsTool.tool(tool(auth, "{\"bucket_id\":\" \"}")), "bucket_id");
		assertInvalid(() -> eventsTool.tool(tool(auth, "{\"bucket_id\":42}")), "bucket_id");
		assertInvalid(() -> eventsTool.tool(tool(auth, "{\"bucket_id\":\"b1\",\"limit\":\"ten\"}")), "limit");
		assertInvalid(() -> eventsTool.tool(tool(auth, "{\"bucket_id\":\"b1\",\"limit\":12.7}")), "limit");
	}

	@Test
	public void testInvalidConstraintFieldWrappedAsInvalidParams() {
		String constraints = ",\"constraints\":[{\"field\":\"no_such_field\",\"op\":\"eq\",\"value\":\"x\"}]";
		assertInvalid(() -> eventsTool.tool(tool(auth, "{\"bucket_id\":\"b1\"" + constraints + "}")), "Invalid query");
		assertInvalid(
			() -> statsTool.tool(tool(auth, "{\"bucket_id\":\"b1\",\"field\":\"weight\"" + constraints + "}")),
			"Invalid query"
		);
	}

	@Test
	public void testUnexpectedFailureHidden() {
		when(events.find(eq("b1"), any(Search.class))).thenThrow(new IllegalStateException("index missing"));
		assertThatThrownBy(() -> eventsTool.tool(tool(auth, "{\"bucket_id\":\"b1\"}")))
			.isInstanceOf(McpException.class)
			.hasMessage("Internal error");
	}

	@Test
	public void testInputSchemas() {
		JsonObject events = parse(eventsTool.schema());
		assertThat(events.getString("type")).isEqualTo("object");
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

	private void assertResult(McpToolResult result) {
		assertThat(result.error()).isFalse();
		assertThat(result.textContents().getFirst().text()).isEqualTo("{\"total\":7}");
	}

	private static void assertInvalid(ThrowingCallable call, String message) {
		assertThatThrownBy(call).isInstanceOf(McpException.class).hasMessageContaining(message);
	}
}
