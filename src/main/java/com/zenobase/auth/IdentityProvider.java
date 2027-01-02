package com.zenobase.auth;

import com.zenobase.models.Identity;
import com.zenobase.models.User;
import java.util.List;
import org.jspecify.annotations.Nullable;

public interface IdentityProvider {
	/** Throws if the identity provider rejects the change or can't be reached. */
	void updateEmail(User user, String newEmail);

	/** Throws if the user can't be deleted. Does nothing if the user is already gone, so callers can retry. */
	void deleteUser(User user);

	/** Throws if the identity provider can't be reached. */
	boolean exists(String externalId);

	List<Passkey> listPasskeys(User user);

	void deletePasskey(User user, String passkeyId);

	@Nullable
	String getApplicationName(Identity client);
}
