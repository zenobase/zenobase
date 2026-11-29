package com.zenobase.mcp.tools;

import static com.zenobase.mcp.McpTestRequests.AUTH;
import static com.zenobase.mcp.McpTestRequests.parse;
import static com.zenobase.mcp.McpTestRequests.text;
import static com.zenobase.mcp.McpTestRequests.tool;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.zenobase.mcp.GrantedBuckets;
import com.zenobase.models.Bucket;
import jakarta.json.JsonObject;
import java.util.List;
import org.junit.jupiter.api.Test;

public class BucketsToolTest {

	private final GrantedBuckets granted = mock(GrantedBuckets.class);
	private final BucketsTool tool = new BucketsTool(granted);

	@Test
	public void testFormatsGrantedBuckets() {
		Bucket bucket = new Bucket("b1");
		bucket.setLabel("Weight");
		when(granted.list(AUTH)).thenReturn(new GrantedBuckets.Result(List.of(bucket), null));

		JsonObject result = call();

		assertThat(result.getJsonArray("buckets")).hasSize(1);
		assertThat(result.getJsonArray("buckets").getJsonObject(0).getString("id")).isEqualTo("b1");
		assertThat(result.getJsonArray("buckets").getJsonObject(0).getString("label")).isEqualTo("Weight");
		assertThat(result.containsKey("_meta")).isFalse();
	}

	@Test
	public void testEmitsConsentHint() {
		when(granted.list(AUTH)).thenReturn(new GrantedBuckets.Result(List.of(), "https://zenobase.test/#/settings"));

		JsonObject result = call();

		assertThat(result.getJsonArray("buckets")).isEmpty();
		assertThat(result.getJsonObject("_meta").getString("consent_url")).isEqualTo(
			"https://zenobase.test/#/settings"
		);
	}

	private JsonObject call() {
		return parse(text(tool.tool(tool(AUTH, "{}"))));
	}
}
