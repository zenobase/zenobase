package com.zenobase.controllers;

import com.auth0.client.mgmt.core.ManagementApiException;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.zenobase.auth.IdentityProvider;
import com.zenobase.commands.ChangeQuotaCommand;
import com.zenobase.commands.ChangeUserEmailCommand;
import com.zenobase.commands.Command;
import com.zenobase.commands.OptInCommand;
import com.zenobase.commands.OptOutCommand;
import com.zenobase.commands.SuspendUserCommand;
import com.zenobase.models.User;
import com.zenobase.models.UserInfo;
import com.zenobase.models.UserProfile;
import com.zenobase.oauth.Authorization;
import com.zenobase.repositories.UserRepository;
import com.zenobase.services.CommandDispatcher;
import com.zenobase.services.UserLookup;
import io.helidon.webserver.http.ServerRequest;
import io.helidon.webserver.http.ServerResponse;
import jakarta.inject.Inject;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class UserController extends ControllerSupport {

	private static final Logger logger = LoggerFactory.getLogger(UserController.class);

	private final UserRepository users;
	private final CommandDispatcher dispatcher;
	private final IdentityProvider identityProvider;

	@Inject
	public UserController(
		AuthorizationContext security,
		UserRepository users,
		CommandDispatcher dispatcher,
		IdentityProvider identityProvider
	) {
		super(security);
		this.users = users;
		this.dispatcher = dispatcher;
		this.identityProvider = identityProvider;
	}

	public void get(ServerRequest req, ServerResponse res) {
		String userId = req.path().pathParameters().get("userId");
		Authorization auth = getCurrentAuthorization(req);
		User user = requireFound(new UserLookup(users).getUser(userId));
		sendOk(res, toJson(user, auth));
	}

	private ObjectNode toJson(User user, @Nullable Authorization auth) {
		return auth != null &&
			auth.getScope() == null &&
			(user.is(auth.getPrincipal()) || users.isSuperuser(auth.getPrincipal()))
			? new UserProfile(user).toJson()
			: new UserInfo(user).toJson();
	}

	public void update(ServerRequest req, ServerResponse res) {
		String userId = req.path().pathParameters().get("userId");
		ObjectNode body = body(req);
		User user = requireFound(new UserLookup(users).getUser(userId), "user not found");
		UpdateUserForm form = new UpdateUserForm(body);
		if (form.getEmail() != null) {
			updateEmail(req, res, form, user);
			return;
		}
		if (form.hasQuota()) {
			updateQuota(req, res, form, user);
			return;
		}
		if (form.isSuspended() != null) {
			updateSuspension(req, res, user, form.isSuspended());
			return;
		}
		if (form.isOptedOut() != null) {
			updateOptedOut(req, res, form, user);
			return;
		}
		throw ResponseStatusException.badRequest("invalid update request");
	}

	private void updateEmail(ServerRequest req, ServerResponse res, UpdateUserForm form, User user) {
		Authorization auth = requireAuthorization(req);
		requireFirstParty(auth);
		requirePermission(user.is(auth.getPrincipal()) || users.isSuperuser(auth.getPrincipal()));
		String email = form.getEmail();
		if (email == null || email.isEmpty()) {
			throw ResponseStatusException.badRequest("invalid email address");
		}
		requireNotSuspended(auth);
		String userName = Objects.requireNonNull(user.getName());
		String userEmail = Objects.requireNonNull(user.getEmail());
		// Goes first: if only the local email changed, the next sync from the identity provider would revert it.
		updateIdentityProviderEmail(user, email);
		String commandId = dispatcher.dispatch(
			new ChangeUserEmailCommand(
				auth.getPrincipal(),
				userName,
				userEmail,
				Objects.requireNonNull(email),
				user.isVerified(),
				false
			)
		);
		setHeader(res, COMMAND_ID, commandId);
		sendNoContent(res);
	}

	private void updateIdentityProviderEmail(User user, String email) {
		try {
			identityProvider.updateEmail(user, email);
		} catch (RuntimeException e) {
			if (e instanceof ManagementApiException api && (api.statusCode() == 400 || api.statusCode() == 409)) {
				throw ResponseStatusException.badRequest("email address rejected");
			}
			logger.error("Email update failed for user {}", user.getId(), e);
			throw ResponseStatusException.internalServerError("failed to update email");
		}
	}

	private void updateSuspension(ServerRequest req, ServerResponse res, User user, boolean suspended) {
		Authorization auth = requireAuthorization(req);
		requireFirstPartySuperuser(users, auth);
		requireNotSuspended(auth);
		Command command = new SuspendUserCommand(
			auth.getPrincipal(),
			Objects.requireNonNull(user.getName()),
			suspended
		);
		String commandId = dispatcher.dispatch(command);
		setHeader(res, COMMAND_ID, commandId);
		sendNoContent(res);
	}

	private void updateQuota(ServerRequest req, ServerResponse res, UpdateUserForm form, User user) {
		Authorization auth = requireAuthorization(req);
		requireFirstPartySuperuser(users, auth);
		requireNotSuspended(auth);
		String commandId = dispatcher.dispatch(
			new ChangeQuotaCommand(auth.getPrincipal(), user.getName(), user.getQuota(), form.getQuota())
		);
		setHeader(res, COMMAND_ID, commandId);
		sendNoContent(res);
	}

	private void updateOptedOut(ServerRequest req, ServerResponse res, UpdateUserForm form, User user) {
		Authorization auth = requireAuthorization(req);
		requireFirstParty(auth);
		requirePermission(user.is(auth.getPrincipal()) || users.isSuperuser(auth.getPrincipal()));
		requireNotSuspended(auth);
		Command c = Objects.requireNonNull(form.isOptedOut())
			? new OptOutCommand(auth.getPrincipal(), Objects.requireNonNull(user.getName()))
			: new OptInCommand(auth.getPrincipal(), Objects.requireNonNull(user.getName()));
		String commandId = dispatcher.dispatch(c);
		setHeader(res, COMMAND_ID, commandId);
		sendNoContent(res);
	}
}
