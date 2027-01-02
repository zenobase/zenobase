package com.zenobase.auth.auth0;

import com.auth0.client.mgmt.ManagementApi;
import com.auth0.client.mgmt.core.ManagementApiException;
import com.auth0.client.mgmt.types.*;
import com.google.common.annotations.VisibleForTesting;
import com.zenobase.auth.IdentityProvider;
import com.zenobase.auth.Passkey;
import com.zenobase.models.Identity;
import com.zenobase.models.User;
import jakarta.inject.Inject;
import jakarta.inject.Named;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class Auth0ManagementService implements IdentityProvider {

	private static final Logger logger = LoggerFactory.getLogger(Auth0ManagementService.class);

	private final ManagementApi client;

	@Inject
	public Auth0ManagementService(
		@Named("auth0.domain") String domain,
		@Named("auth0.m2m.domain") String m2mDomain,
		@Named("auth0.m2m.client_id") String clientId,
		@Named("auth0.m2m.client_secret") String clientSecret
	) {
		// The Management API only accepts tokens whose audience is the *canonical* Auth0 tenant
		// (https://<tenant>/api/v2/) — custom domains are not allowed for M2M-to-Management API.
		// Prefer `auth0.m2m.domain` (canonical) when set; otherwise fall back to `auth0.domain`
		// (which is fine when it's already the canonical tenant). The SDK's .domain(...) wants a
		// bare hostname and prepends https:// itself, so strip any scheme our config carries.
		String host = (m2mDomain.isEmpty() ? domain : m2mDomain).replaceFirst("^https?://", "");
		this.client = ManagementApi.builder().domain(host).clientCredentials(clientId, clientSecret).build();
	}

	@VisibleForTesting
	Auth0ManagementService(ManagementApi client) {
		this.client = client;
	}

	@Override
	public void updateEmail(User user, String newEmail) {
		String externalId = user.getExternalId();
		if (externalId == null) {
			return;
		}
		client
			.users()
			.update(externalId, UpdateUserRequestContent.builder().email(newEmail).emailVerified(false).build());
		logger.info("Updated Auth0 email for user {}", externalId);
	}

	@Override
	public void deleteUser(User user) {
		String externalId = user.getExternalId();
		if (externalId == null) {
			// external_id is back-filled on Auth0 login (see Auth0UserSynchronizer), but legacy
			// users who haven't logged in since that wired up still have it null locally even
			// though they exist in Auth0. Fall back to a username lookup so we don't leave the
			// Auth0 record behind.
			externalId = lookupExternalIdByUsername(user.getName());
		}
		if (externalId == null) {
			return;
		}
		try {
			client.users().delete(externalId);
			logger.info("Deleted Auth0 user {}", externalId);
		} catch (ManagementApiException e) {
			if (e.statusCode() != 404) {
				throw e;
			}
		}
	}

	@Override
	public boolean exists(String externalId) {
		try {
			client.users().get(externalId);
			return true;
		} catch (ManagementApiException e) {
			if (e.statusCode() == 404) {
				return false;
			}
			throw e;
		}
	}

	private @Nullable String lookupExternalIdByUsername(@Nullable String username) {
		if (username == null) {
			return null;
		}
		var params = ListUsersRequestParameters.builder()
			.q("username:\"" + username + "\"")
			.searchEngine(SearchEngineVersionsEnum.V3)
			.perPage(2)
			.build();
		var iter = client.users().list(params).iterator();
		if (!iter.hasNext()) {
			return null;
		}
		var first = iter.next();
		if (iter.hasNext()) {
			throw new IllegalStateException("Multiple Auth0 users found for username " + username);
		}
		return first.getUserId().orElse(null);
	}

	@Override
	public List<Passkey> listPasskeys(User user) {
		String externalId = user.getExternalId();
		if (externalId == null) {
			return List.of();
		}
		try {
			List<Passkey> passkeys = new ArrayList<>();
			client
				.users()
				.authenticationMethods()
				.list(externalId)
				.forEach(method -> {
					if (AuthenticationMethodTypeEnum.PASSKEY.equals(method.getType())) {
						passkeys.add(
							new Passkey(
								method.getId(),
								method.getName().orElse(null),
								method.getCreatedAt().toString(),
								method.getLastAuthAt().map(OffsetDateTime::toString).orElse(null),
								method.getUserAgent().orElse(null)
							)
						);
					}
				});
			return List.copyOf(passkeys);
		} catch (Exception e) {
			logger.error("Failed to list Auth0 passkeys for user {}", externalId, e);
			return List.of();
		}
	}

	@Override
	public void deletePasskey(User user, String passkeyId) {
		String externalId = user.getExternalId();
		if (externalId == null) {
			return;
		}
		var method = client.users().authenticationMethods().get(externalId, passkeyId);
		if (!AuthenticationMethodTypeEnum.PASSKEY.equals(method.getType())) {
			throw new IllegalArgumentException("authentication method is not a passkey");
		}
		client.users().authenticationMethods().delete(externalId, passkeyId);
		logger.info("Deleted Auth0 passkey {} for user {}", passkeyId, externalId);
	}

	@Override
	public @Nullable String getApplicationName(Identity application) {
		try {
			if (application.id().startsWith("https://")) {
				// CIMD client_ids are URLs; Auth0 stores them as external_client_id on an Application with its own id.
				var params = ListClientsRequestParameters.builder()
					.externalClientId(application.id())
					.fields("name")
					.build();
				var iter = client.clients().list(params).iterator();
				return iter.hasNext() ? iter.next().getName().orElse(null) : null;
			}
			return client.clients().get(application.id()).getName().orElse(null);
		} catch (Exception e) {
			logger.warn("Failed to look up Auth0 application name for {}", application.id(), e);
			return null;
		}
	}
}
