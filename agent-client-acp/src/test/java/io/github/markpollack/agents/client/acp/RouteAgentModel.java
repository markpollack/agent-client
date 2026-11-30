/*
 * Copyright (c) 2024-2026 Mark Pollack
 * See LICENSE in the repository root for project-specific Business Source License terms.
 */

package io.github.markpollack.agents.client.acp;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import com.agentclientprotocol.sdk.spec.AcpSchema;
import io.github.markpollack.agents.model.AgentGeneration;
import io.github.markpollack.agents.model.AgentGenerationMetadata;
import io.github.markpollack.agents.model.AgentModel;
import io.github.markpollack.agents.model.AgentResponse;
import io.github.markpollack.agents.model.AgentResponseMetadata;
import io.github.markpollack.agents.model.AgentTaskRequest;

/**
 * The parity TCK's view of one route: each call connects to the CLI by that route alone,
 * sends the goal as one prompt in the request's directory, approves what it is asked, and
 * returns the streamed text.
 */
@SuppressWarnings("removal")
final class RouteAgentModel implements AgentModel {

	private final AcpCli cli;

	private final AcpRoute route;

	private final AcpSessionOptions options;

	RouteAgentModel(AcpCli cli, AcpRoute route, AcpSessionOptions options) {
		this.cli = cli;
		this.route = route;
		this.options = options;
	}

	@Override
	public AgentResponse call(AgentTaskRequest request) {
		var text = new StringBuilder();
		Instant start = Instant.now();
		Duration timeout = request.options() != null && request.options().getTimeout() != null
				? request.options().getTimeout() : Duration.ofMinutes(10);
		String finish;
		try (var connection = AcpRoutes.connect(AcpRouteRequest.builder(this.cli)
			.routes(this.route)
			.workingDirectory(request.workingDirectory())
			.options(this.options)
			.requestTimeout(timeout)
			.sessionUpdates(notification -> {
				if (notification.update() instanceof AcpSchema.AgentMessageChunk chunk
						&& chunk.content() instanceof AcpSchema.TextContent content)
					text.append(content.text());
			})
			.permissions(RouteAgentModel::allow)
			.build())) {
			var response = connection.prompt(request.goal());
			finish = response.stopReason() == AcpSchema.StopReason.END_TURN ? "SUCCESS" : "ERROR";
		}
		catch (RuntimeException ex) {
			text.append(ex.getMessage());
			finish = "ERROR";
		}
		return new AgentResponse(
				List.of(new AgentGeneration(text.toString(),
						new AgentGenerationMetadata(finish, Map.of("route", this.route.name())))),
				AgentResponseMetadata.builder()
					.model(this.cli.name() + "/" + this.route)
					.duration(Duration.between(start, Instant.now()))
					.build());
	}

	static AcpSchema.RequestPermissionResponse allow(AcpSchema.RequestPermissionRequest request) {
		var allow = request.options()
			.stream()
			.filter(option -> option.kind() == AcpSchema.PermissionOptionKind.ALLOW_ONCE
					|| option.kind() == AcpSchema.PermissionOptionKind.ALLOW_ALWAYS)
			.findFirst();
		return new AcpSchema.RequestPermissionResponse(allow.<AcpSchema.RequestPermissionOutcome>map(
				option -> new AcpSchema.PermissionSelected("selected", option.optionId(), null))
			.orElse(new AcpSchema.PermissionCancelled("cancelled")), null);
	}

	@Override
	public boolean isAvailable() {
		return true;
	}

}
