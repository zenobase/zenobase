package com.zenobase.mcp;

import com.zenobase.models.Bucket;
import com.zenobase.models.ExternalClient;
import com.zenobase.models.Identity;
import com.zenobase.models.Role;
import com.zenobase.oauth.Authorization;
import com.zenobase.repositories.BucketRepository;
import com.zenobase.repositories.ExternalClientRepository;
import io.helidon.extensions.mcp.server.McpException;
import io.helidon.jsonrpc.core.JsonRpcError;
import jakarta.inject.Inject;
import jakarta.inject.Named;

/**
 * Whether an MCP request may read a bucket: the user needs {@link Role#VIEWER} and the client a
 * {@code readable_buckets} grant. A missing bucket is {@code INVALID_PARAMS}; anything else is a
 * {@link ConsentRequiredException}, which tools return as an {@code isError} result.
 */
public class ConsentEnforcer {

	private final BucketRepository buckets;
	private final ExternalClientRepository clients;
	private final String webHostname;

	@Inject
	public ConsentEnforcer(
		BucketRepository buckets,
		ExternalClientRepository clients,
		@Named("web.hostname") String webHostname
	) {
		this.buckets = buckets;
		this.clients = clients;
		this.webHostname = webHostname;
	}

	/** Returns the bucket if this user and client may read it. */
	public Bucket requireRead(Authorization auth, String bucketId) {
		Identity clientId = auth.getClient();
		if (clientId == null) {
			throw new ConsentRequiredException("Token has no client identifier. Consent URL: " + consentUrl());
		}
		Bucket bucket = buckets.find(bucketId);
		if (bucket == null) {
			throw new McpException(JsonRpcError.INVALID_PARAMS, "Bucket not found: " + bucketId);
		}
		if (!bucket.hasRole(auth, Role.VIEWER)) {
			throw new ConsentRequiredException("No access to bucket: " + bucketId + ". Consent URL: " + consentUrl());
		}
		ExternalClient client = clients.find(auth.getPrincipal(), clientId);
		if (client == null || !client.canRead(bucketId)) {
			throw new ConsentRequiredException(
				"This bucket has not been granted to this client. Consent URL: " + consentUrl()
			);
		}
		return bucket;
	}

	public String consentUrl() {
		return webHostname + "/#/settings";
	}
}
