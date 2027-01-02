package com.zenobase.controllers;

import com.auth0.client.mgmt.core.ManagementApiException;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.zenobase.auth.IdentityProvider;
import com.zenobase.auth.Passkey;
import com.zenobase.commands.*;
import com.zenobase.json.Nodes;
import com.zenobase.models.Identity;
import com.zenobase.models.User;
import com.zenobase.oauth.Authorization;
import com.zenobase.queries.BucketQuery;
import com.zenobase.queries.CredentialsQuery;
import com.zenobase.queries.ExternalClientQuery;
import com.zenobase.queries.TaskQuery;
import com.zenobase.repositories.BucketRepository;
import com.zenobase.repositories.CredentialsRepository;
import com.zenobase.repositories.ExternalClientRepository;
import com.zenobase.repositories.TaskRepository;
import com.zenobase.repositories.UserRepository;
import com.zenobase.services.CommandDispatcher;
import com.zenobase.services.UserLookup;
import io.helidon.webserver.http.ServerRequest;
import io.helidon.webserver.http.ServerResponse;
import jakarta.inject.Inject;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class AccountController extends ControllerSupport {

	private static final Logger logger = LoggerFactory.getLogger(AccountController.class);

	private final UserRepository users;
	private final BucketRepository buckets;
	private final TaskRepository tasks;
	private final CredentialsRepository credentials;
	private final ExternalClientRepository externalClients;
	private final CommandDispatcher dispatcher;
	private final IdentityProvider identityProvider;

	@Inject
	public AccountController(
		AuthorizationContext security,
		UserRepository users,
		BucketRepository buckets,
		TaskRepository tasks,
		CredentialsRepository credentials,
		ExternalClientRepository externalClients,
		CommandDispatcher dispatcher,
		IdentityProvider identityProvider
	) {
		super(security);
		this.users = users;
		this.buckets = buckets;
		this.tasks = tasks;
		this.credentials = credentials;
		this.externalClients = externalClients;
		this.dispatcher = dispatcher;
		this.identityProvider = identityProvider;
	}

	public void close(ServerRequest req, ServerResponse res) {
		String userId = req.path().pathParameters().get("userId");
		Authorization auth = requireAuthorization(req);
		User user = requireFound(new UserLookup(users).getUser(userId));
		requireFirstParty(auth);
		requirePermission(user.is(auth.getPrincipal()) || users.isSuperuser(auth.getPrincipal()));
		if (!user.is(auth.getPrincipal())) {
			requireNotSuspended(auth);
		}
		Command command = buildCloseAccountCommand(auth.getPrincipal(), user);
		// Goes first: if it fails, nothing has changed yet, and if the local part fails, closing again completes it.
		try {
			identityProvider.deleteUser(user);
		} catch (RuntimeException e) {
			logger.error("Identity provider couldn't delete user {}", user.getId(), e);
			throw ResponseStatusException.internalServerError("failed to close account");
		}
		String commandId = dispatcher.dispatch(command);
		setHeader(res, COMMAND_ID, commandId);
		sendNoContent(res);
	}

	public Command buildCloseAccountCommand(Identity principal, User user) {
		var command = new CompoundCommand(
			principal,
			String.format("closed account %s", user.getName()),
			String.format("reopened account %s", user.getName())
		);
		command.add(new DeleteUserCommand(principal, user));
		buckets.find(new BucketQuery().principalEqualTo(user.asIdentity()).isAlias(true), bucket ->
			command.add(new DeleteBucketCommand(principal, bucket))
		);
		buckets.find(new BucketQuery().principalEqualTo(user.asIdentity()).isAlias(false), bucket ->
			command.add(new DeleteBucketCommand(principal, bucket))
		);
		tasks.find(new TaskQuery().principalEqualTo(user.asIdentity()), task ->
			command.add(new DeleteTaskCommand(principal, task))
		);
		credentials.find(new CredentialsQuery().principalEqualTo(user.asIdentity()), credentials ->
			command.add(new DeleteCredentialsCommand(principal, credentials))
		);
		externalClients.find(new ExternalClientQuery().userEqualTo(user.asIdentity()), externalClient ->
			command.add(new DeleteExternalClientCommand(principal, externalClient))
		);
		return command;
	}

	public void listPasskeys(ServerRequest req, ServerResponse res) {
		String userId = req.path().pathParameters().get("userId");
		Authorization auth = requireAuthorization(req);
		User user = requireFound(new UserLookup(users).getUser(userId));
		requireFirstParty(auth);
		requirePermission(user.is(auth.getPrincipal()));
		ArrayNode passkeys = Nodes.newArray();
		for (Passkey passkey : identityProvider.listPasskeys(user)) {
			passkeys.add(toJson(passkey));
		}
		sendOk(res, passkeys);
	}

	public void deletePasskey(ServerRequest req, ServerResponse res) {
		String userId = req.path().pathParameters().get("userId");
		String passkeyId = req.path().pathParameters().get("passkeyId");
		Authorization auth = requireAuthorization(req);
		User user = requireFound(new UserLookup(users).getUser(userId));
		requireFirstParty(auth);
		requirePermission(user.is(auth.getPrincipal()));
		try {
			identityProvider.deletePasskey(user, passkeyId);
		} catch (IllegalArgumentException e) {
			throw ResponseStatusException.notFound();
		} catch (ManagementApiException e) {
			if (e.statusCode() == 404) {
				throw ResponseStatusException.notFound();
			}
			logger.error("Passkey delete failed for user {}", user.getId(), e);
			throw ResponseStatusException.internalServerError("failed to delete passkey");
		} catch (RuntimeException e) {
			logger.error("Passkey delete failed for user {}", user.getId(), e);
			throw ResponseStatusException.internalServerError("failed to delete passkey");
		}
		sendNoContent(res);
	}

	private static ObjectNode toJson(Passkey passkey) {
		ObjectNode node = Nodes.newObject();
		node.put("id", passkey.id());
		if (passkey.name() != null) {
			node.put("name", passkey.name());
		}
		node.put("created", passkey.createdAt());
		if (passkey.lastAuthAt() != null) {
			node.put("last_auth", passkey.lastAuthAt());
		}
		if (passkey.userAgent() != null) {
			node.put("user_agent", passkey.userAgent());
		}
		return node;
	}
}
