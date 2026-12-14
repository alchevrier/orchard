package com.orchard.backend.pilot

import io.ktor.http.HttpStatusCode
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get

fun Route.pilotRoutes(service: PilotService) {
    get("/api/pilot/status") {
        val scope = call.request.queryParameters.getAll("projectId")
        val projectId = scope?.singleOrNull()?.toIntOrNull()?.takeIf { it > 0 }
        if (scope != null && projectId == null) {
            call.respond(HttpStatusCode.BadRequest, mapOf("message" to "Supply projectId once as a positive integer."))
            return@get
        }
        val levels = call.request.queryParameters.getAll("trace")
        val level = if (levels == null) PilotTraceLevel.COMPACT else PilotTraceLevel.entries.singleOrNull {
            it.name == levels.singleOrNull()
        }
        if (level == null) {
            call.respond(HttpStatusCode.BadRequest, mapOf("message" to "Supply trace once: COMPACT, DECISION or DIAGNOSTIC."))
            return@get
        }
        call.respond(service.status(projectId, level))
    }
    get("/api/pilot/intake") {
        val scope = call.request.queryParameters.getAll("conversationId")
        val conversationId = scope?.singleOrNull()?.toLongOrNull()?.takeIf { it > 0 }
        if (scope != null && conversationId == null) {
            call.respond(HttpStatusCode.BadRequest, mapOf("message" to "Supply conversationId once as a positive integer."))
            return@get
        }
        val status = service.intakeStatus(conversationId)
        if (status == null) {
            call.respond(HttpStatusCode.NotFound, mapOf("message" to "The requested intake conversation or service is unavailable."))
        } else call.respond(status)
    }
    get("/api/pilot/state-atlas") {
        call.respond(service.atlas())
    }
}
