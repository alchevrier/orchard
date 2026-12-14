#!/usr/bin/env python3

import argparse
import json
import os
import sys
import urllib.error
import urllib.request
from typing import Optional


def fetch_json(base_url: str, path: str, timeout: float) -> object:
    url = f"{base_url.rstrip('/')}{path}"
    try:
        with urllib.request.urlopen(url, timeout=timeout) as response:
            return json.loads(response.read())
    except urllib.error.HTTPError as error:
        detail = error.read().decode("utf-8", errors="replace")[:512]
        raise RuntimeError(f"{url} returned HTTP {error.code}: {detail}") from error
    except urllib.error.URLError as error:
        raise RuntimeError(f"Could not reach {url}: {error.reason}") from error


def fetch_status(
    base_url: str, timeout: float, project_id: Optional[int], intake: bool, conversation_id: Optional[int],
    trace: Optional[str] = None,
) -> dict:
    path = "/api/pilot/intake" if intake or conversation_id is not None else "/api/pilot/status"
    if project_id is not None:
        path += f"?projectId={project_id}"
    if conversation_id is not None:
        path += f"?conversationId={conversation_id}"
    if trace:
        path += ("&" if project_id is not None else "?") + f"trace={trace}"
    status = fetch_json(base_url, path, timeout)
    if not isinstance(status, dict):
        raise RuntimeError("Orchard returned an invalid pilot status projection")
    if project_id is not None and status.get("projectScopeId") != project_id:
        raise RuntimeError(f"Orchard did not return status scoped to project {project_id}; ignoring its actions.")
    if conversation_id is not None and status.get("conversationScopeId") != conversation_id:
        raise RuntimeError(f"Orchard did not return intake scoped to conversation {conversation_id}; ignoring its actions.")
    return status


def main() -> int:
    parser = argparse.ArgumentParser(description="Read Orchard's deterministic AI pilot surface.")
    parser.add_argument(
        "command",
        choices=("preflight", "status", "atlas"),
        nargs="?",
        default="preflight",
        help="Verify Orchard/provider readiness, read compact status, or read the state atlas.",
    )
    parser.add_argument("domain", nargs="?", help="Atlas domain ID to return.")
    parser.add_argument(
        "--base-url",
        default=os.environ.get("ORCHARD_BASE_URL", "http://127.0.0.1:8085"),
        help="Orchard base URL (default: ORCHARD_BASE_URL or http://127.0.0.1:8085).",
    )
    parser.add_argument("--timeout", type=float, default=10.0, help="HTTP timeout in seconds.")
    parser.add_argument("--trace", choices=("COMPACT", "DECISION", "DIAGNOSTIC"), help="Compile review detail for status.")
    scope = parser.add_mutually_exclusive_group()
    scope.add_argument("--project-id", type=int, help="Scope status and preflight to this project.")
    scope.add_argument("--intake", action="store_true", help="Read status or preflight for a new project intake.")
    scope.add_argument("--conversation-id", type=int, help="Scope intake status and preflight to this conversation.")
    args = parser.parse_args()
    if args.trace and (args.command != "status" or args.intake or args.conversation_id is not None):
        parser.error("--trace applies only to run status")
    if any(value is not None and value <= 0 for value in (args.project_id, args.conversation_id)):
        parser.error("scope IDs must be positive integers")
    if args.command == "atlas" and (args.intake or args.project_id is not None or args.conversation_id is not None):
        parser.error("scope flags apply only to status and preflight")

    try:
        if args.command == "preflight":
            if args.domain:
                parser.error("preflight does not accept a domain")
            status = fetch_status(args.base_url, args.timeout, args.project_id, args.intake, args.conversation_id)
            catalog = fetch_json(args.base_url, "/api/model-providers", args.timeout)
            inspection = fetch_json(args.base_url, "/api/model-providers/inspection", args.timeout)
            if not isinstance(catalog, dict) or not isinstance(inspection, list):
                raise RuntimeError("Orchard returned an invalid pilot or provider projection")
            model_actions = [
                action
                for action in status.get("authorizedActions", [])
                if str(action.get("costClass", "")).startswith("MODEL")
            ]
            enabled_endpoints = [endpoint for endpoint in catalog.get("endpoints", []) if endpoint.get("enabled", True)]
            reachable = [endpoint for endpoint in inspection if endpoint.get("reachable") is True]
            issues = []
            if model_actions and not enabled_endpoints:
                issues.append("A model-backed action is authorized but no model endpoint is enabled.")
            if model_actions and not reachable:
                issues.append("A model-backed action is authorized but no configured provider is reachable.")
            result = {
                "ready": not issues,
                "baseUrl": args.base_url.rstrip("/"),
                "pilotState": status.get("state"),
                "modelActionRequired": bool(model_actions),
                "authorizedModelActions": [action.get("id") for action in model_actions],
                "configuredProviders": [
                    {
                        "endpointId": endpoint.get("endpointId"),
                        "protocol": endpoint.get("protocol"),
                        "baseUrl": endpoint.get("baseUrl"),
                    }
                    for endpoint in enabled_endpoints
                ],
                "providerInspection": inspection,
                "issues": issues,
            }
            if args.project_id is not None:
                result["projectScopeId"] = args.project_id
            if args.conversation_id is not None:
                result["conversationScopeId"] = args.conversation_id
        elif args.command == "status":
            if args.domain:
                parser.error("status does not accept a domain")
            result = fetch_status(args.base_url, args.timeout, args.project_id, args.intake, args.conversation_id, args.trace)
        else:
            atlas = fetch_json(args.base_url, "/api/pilot/state-atlas", args.timeout)
            if not isinstance(atlas, list):
                raise RuntimeError("Orchard returned an invalid state atlas")
            if args.domain:
                result = next((item for item in atlas if item.get("id") == args.domain), None)
                if result is None:
                    available = ", ".join(item.get("id", "") for item in atlas)
                    raise RuntimeError(f"Unknown atlas domain {args.domain}. Available: {available}")
            else:
                result = {
                    "domains": [
                        {
                            "id": item.get("id"),
                            "states": len(item.get("states", [])),
                            "transitions": len(item.get("transitions", [])),
                        }
                        for item in atlas
                    ]
                }
        print(json.dumps(result, indent=2, sort_keys=True))
        return 0
    except RuntimeError as error:
        print(str(error), file=sys.stderr)
        return 1


if __name__ == "__main__":
    raise SystemExit(main())
