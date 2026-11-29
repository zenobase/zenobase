package com.zenobase.mcp;

/**
 * Thrown when a client passes auth but isn't permitted to read the requested bucket. The message embeds the consent URL;
 * tools return it as an {@code isError} result so the model can guide the user to grant access.
 */
public class ConsentRequiredException extends RuntimeException {

	public ConsentRequiredException(String message) {
		super(message);
	}
}
