package com.zenobase.mcp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.helidon.extensions.mcp.server.McpException;
import org.junit.jupiter.api.Test;

public class McpErrorsTest {

	@Test
	public void testReturnsResult() {
		assertThat(McpErrors.guard(() -> "ok")).isEqualTo("ok");
	}

	@Test
	public void testMcpExceptionPassesThrough() {
		McpException e = new McpException(-32602, "Bucket not found: x");
		assertThatThrownBy(() ->
			McpErrors.guard(() -> {
				throw e;
			})
		).isSameAs(e);
	}

	@Test
	public void testInternalMessageHidden() {
		assertThatThrownBy(() ->
			McpErrors.guard(() -> {
				throw new IllegalStateException("index zeno-events missing");
			})
		)
			.isInstanceOf(McpException.class)
			.hasMessage("Internal error");
	}
}
