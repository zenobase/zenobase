package com.zenobase.tasks;

import java.io.Serial;

/** The provider refused a request, e.g. because our API key lacks access. The message is shown to the user. */
public class AccessRefusedException extends CredentialsException {

	@Serial
	private static final long serialVersionUID = 1L;

	public AccessRefusedException(String message) {
		super(message);
	}
}
