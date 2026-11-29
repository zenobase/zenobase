package com.zenobase;

import com.google.inject.Injector;
import com.zenobase.controllers.*;
import com.zenobase.filters.*;
import com.zenobase.mcp.McpAuthFilter;
import com.zenobase.mcp.ProtectedResourceMetadataController;
import com.zenobase.mcp.resources.BucketResourceProvider;
import com.zenobase.mcp.tools.BucketsTool;
import com.zenobase.mcp.tools.EventsTool;
import com.zenobase.mcp.tools.HistogramTool;
import com.zenobase.mcp.tools.SchemaTool;
import com.zenobase.mcp.tools.StatsTool;
import com.zenobase.mcp.tools.TermsTool;
import com.zenobase.mcp.tools.TimelineTool;
import com.zenobase.services.QuotaException;
import com.zenobase.tasks.InvalidStatusException;
import io.helidon.extensions.mcp.server.McpServerConfig;
import io.helidon.extensions.mcp.server.McpServerFeature;
import io.helidon.http.HeaderNames;
import io.helidon.http.HttpException;
import io.helidon.webserver.http.HttpRouting;
import io.helidon.webserver.http.ServerResponse;
import io.sentry.Sentry;
import org.opensearch.client.opensearch._types.OpenSearchException;
import org.scribe.exceptions.OAuthConnectionException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

class Routing {

	private static final Logger logger = LoggerFactory.getLogger(Routing.class);

	static void buildRouting(HttpRouting.Builder routing, Injector injector) {
		// Filters
		routing.addFilter(new SecurityHeadersFilter());
		routing.addFilter(new TracingFilter());
		routing.addFilter(injector.getInstance(LogContextFilter.class));
		routing.addFilter(new MetricsFilter());
		routing.addFilter(injector.getInstance(ScopeFilter.class));
		routing.addFilter(injector.getInstance(GatekeeperFilter.class));
		routing.addFilter(injector.getInstance(ExternalGrantFilter.class));

		// Error handlers
		routing.error(ResponseStatusException.class, (req, res, e) -> e.send(res));
		routing.error(HttpException.class, (req, res, e) -> {
			ControllerSupport.sendError(res, e.status(), String.valueOf(e.getMessage()));
		});
		routing.error(QuotaException.class, (req, res, e) -> {
			ControllerSupport.sendForbidden(res, String.valueOf(e.getMessage()));
		});
		routing.error(OpenSearchException.class, (req, res, e) -> {
			logger.warn("Unhandled OpenSearch exception", e);
			Sentry.captureException(e, scope -> {
				scope.setContexts("opensearch.status", e.status());
				scope.setContexts("opensearch.type", e.error().type());
				scope.setContexts("opensearch.reason", e.error().reason());
				scope.setContexts(
					"opensearch.root_causes",
					e
						.error()
						.rootCause()
						.stream()
						.map(rc -> rc.type() + ": " + rc.reason())
						.toList()
				);
			});
			ControllerSupport.sendInternalServerError(res, "internal error");
		});
		routing.error(OAuthConnectionException.class, (req, res, e) -> sendExternalServiceUnavailable(res, e));
		routing.error(InvalidStatusException.class, (req, res, e) -> {
			if (e.isTransient()) {
				sendExternalServiceUnavailable(res, e);
			} else {
				sendUnhandled(res, e);
			}
		});
		routing.error(Exception.class, (req, res, e) -> sendUnhandled(res, e));

		// Robots
		routing.get("/robots.txt", (req, res) -> {
			res.header(HeaderNames.CONTENT_TYPE, "text/plain");
			res.send("User-agent: *\nDisallow: /\n");
		});

		// Status
		var status = injector.getInstance(StatusController.class);
		routing.get("/status", status::get);
		routing.post("/status", status::post);

		// Who
		var who = injector.getInstance(WhoController.class);
		routing.get("/who", who::who);

		// Quota
		var quota = injector.getInstance(QuotaController.class);
		routing.get("/users/{userId}/quota", quota::get);
		routing.post("/users/{userId}/quota", quota::post);

		// Users
		var userList = injector.getInstance(UserListController.class);
		routing.get("/users/", userList::find);

		var user = injector.getInstance(UserController.class);
		routing.get("/users/{userId}", user::get);
		routing.post("/users/{userId}", user::update);

		// Accounts
		var account = injector.getInstance(AccountController.class);
		routing.delete("/users/{userId}", account::close);
		routing.get("/users/{userId}/passkeys", account::listPasskeys);
		routing.delete("/users/{userId}/passkeys/{passkeyId}", account::deletePasskey);

		// Buckets
		var bucketList = injector.getInstance(BucketListController.class);
		routing.get("/buckets/", bucketList::findAll);
		routing.post("/buckets/", bucketList::post);

		var userBuckets = injector.getInstance(BucketListController.class);
		routing.get("/users/{userId}/buckets/", userBuckets::findByUser);

		var bucket = injector.getInstance(BucketController.class);
		routing.get("/buckets/{bucketId}", bucket::get);
		routing.get("/buckets/{bucketId}/label", bucket::getLabel);
		routing.put("/buckets/{bucketId}", bucket::update);
		routing.delete("/buckets/{bucketId}", bucket::delete);

		// Schema
		var schema = injector.getInstance(BucketSchemaController.class);
		routing.get("/buckets/{bucketId}/schema", schema::get);

		// Events
		var eventList = injector.getInstance(EventListController.class);
		routing.get("/buckets/{bucketId}/", eventList::find);
		routing.post("/buckets/{bucketId}/", eventList::post);

		routing.get("/events/", eventList::countAll);
		routing.get("/users/{userId}/events/", eventList::countByUser);

		var event = injector.getInstance(EventController.class);
		routing.get("/buckets/{bucketId}/{eventId}", event::get);
		routing.put("/buckets/{bucketId}/{eventId}", event::update);
		routing.delete("/buckets/{bucketId}/{eventId}", event::delete);

		// Tags
		var tags = injector.getInstance(TagController.class);
		routing.get("/buckets/{bucketId}/tags/", tags::get);

		// Journal
		var journal = injector.getInstance(JournalController.class);
		routing.get("/journal/", journal::findAll);
		routing.get("/users/{userId}/journal/", journal::findByUser);
		routing.post("/journal/", journal::post);

		// Credentials
		var credentialsList = injector.getInstance(CredentialsListController.class);
		routing.get("/credentials/", credentialsList::findAll);
		routing.get("/users/{userId}/credentials/", credentialsList::findByUser);
		routing.post("/credentials/", credentialsList::post);

		var credentials = injector.getInstance(CredentialsController.class);
		routing.get("/credentials/{credentialsId}", credentials::get);
		routing.post("/credentials/{credentialsId}", credentials::update);
		routing.delete("/credentials/{credentialsId}", credentials::delete);

		// Tasks
		var taskList = injector.getInstance(TaskListController.class);
		routing.get("/tasks/", taskList::findAll);
		routing.get("/buckets/{bucketId}/tasks/", taskList::findByBucket);
		routing.get("/users/{userId}/tasks/", taskList::findByUser);
		routing.post("/tasks/", taskList::post);

		var task = injector.getInstance(TaskController.class);
		routing.get("/tasks/{taskId}", task::get);
		routing.post("/tasks/{taskId}", task::update);
		routing.delete("/tasks/{taskId}", task::delete);

		// Credentials callback (third-party OAuth provider redirect target)
		var credentialsCallback = injector.getInstance(CredentialsCallbackController.class);
		routing.get("/oauth/callback/{id}", credentialsCallback::callback);

		// Snapshots
		var snapshot = injector.getInstance(SnapshotController.class);
		routing.get("/snapshots/", snapshot::findAll);
		routing.delete("/snapshots/{snapshotId}", snapshot::delete);
		routing.post("/snapshots/", snapshot::snapshot);

		// Jobs
		var scheduler = injector.getInstance(SchedulerController.class);
		routing.get("/jobs/", scheduler::findAll);

		// Utility
		var og = injector.getInstance(OpenGraphController.class);
		routing.get("/og", og::get);

		// External clients (third-party / MCP grants)
		var externalClients = injector.getInstance(ExternalClientController.class);
		routing.get("/external-clients/", externalClients::listAll);
		routing.get("/users/{userId}/external-clients/", externalClients::list);
		routing.put("/users/{userId}/external-clients/{+clientId}", externalClients::put);
		routing.delete("/users/{userId}/external-clients/{+clientId}", externalClients::revoke);

		// MCP — Helidon's McpServerFeature handles JSON-RPC envelope, dispatch, capabilities, notifications.
		// McpAuthFilter runs first on /mcp paths to enforce Auth0 external-scope tokens, attach the Authorization
		// to the request context for tools/resources to consume, and surface the RFC 9728 challenge on 401.
		routing.addFilter(injector.getInstance(McpAuthFilter.class));
		routing.addFeature(mcpServer(injector));

		var protectedResource = injector.getInstance(ProtectedResourceMetadataController.class);
		routing.get("/.well-known/oauth-protected-resource", protectedResource::get);
	}

	static McpServerFeature mcpServer(Injector injector) {
		return McpServerConfig.builder()
			.path("/mcp")
			.name("zenobase")
			.version("1")
			.instructions(
				"Zenobase is the user's personal data tracker. Call the `buckets` tool first to see what data the user " +
					"has granted you access to. If `buckets` returns an empty list with a `_meta.consent_url`, tell the " +
					"user they need to grant bucket access at that URL (the \"Access you've granted others\" section of " +
					"Settings) before you can read any data. When the user asks about specific data, use the appropriate " +
					"tool (events/histogram/stats/terms/timeline) with a bucket_id from the `buckets` listing."
			)
			.stateless(true)
			.addTool(injector.getInstance(BucketsTool.class))
			.addTool(injector.getInstance(SchemaTool.class))
			.addTool(injector.getInstance(EventsTool.class))
			.addTool(injector.getInstance(StatsTool.class))
			.addTool(injector.getInstance(HistogramTool.class))
			.addTool(injector.getInstance(TimelineTool.class))
			.addTool(injector.getInstance(TermsTool.class))
			.addResource(injector.getInstance(BucketResourceProvider.class))
			.build();
	}

	private static void sendExternalServiceUnavailable(ServerResponse res, Exception e) {
		logger.warn("External service unavailable: {}", e.getMessage());
		ControllerSupport.sendServiceUnavailable(res, "external service unavailable");
	}

	private static void sendUnhandled(ServerResponse res, Exception e) {
		logger.warn("Unhandled exception", e);
		Sentry.captureException(e);
		ControllerSupport.sendInternalServerError(res, "internal error");
	}
}
