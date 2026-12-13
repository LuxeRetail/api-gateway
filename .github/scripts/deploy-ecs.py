"""Deploy one service and reject a silent ECS circuit-breaker rollback."""
import json
import os
import subprocess
import time


def aws(*args):
    result = subprocess.run(["aws", *args, "--output", "json"], check=True,
                            capture_output=True, text=True)
    return json.loads(result.stdout) if result.stdout.strip() else {}


def main():
    cluster, service, image = (os.environ[key] for key in ("ECS_CLUSTER", "ECS_SERVICE", "IMAGE_URI"))
    result = aws("ecs", "describe-services", "--cluster", cluster, "--services", service)
    if result.get("failures") or len(result.get("services", [])) != 1:
        raise RuntimeError("ECS service missing: apply the prod foundation first")
    current = result["services"][0]
    family = current["taskDefinition"].split("/")[-1].rsplit(":", 1)[0]
    # Pick up the newest CloudFormation configuration, then replace only its image.
    task = aws("ecs", "describe-task-definition", "--task-definition", family)["taskDefinition"]
    for field in ("taskDefinitionArn", "revision", "status", "requiresAttributes",
                  "compatibilities", "registeredAt", "registeredBy", "deregisteredAt"):
        task.pop(field, None)
    containers = [item for item in task["containerDefinitions"] if item["name"] == service]
    if len(containers) != 1:
        raise RuntimeError("Task container does not match the requested service")
    containers[0]["image"] = image
    # Contains secret ARNs, never the secret values.
    with open("deployment-task.json", "w", encoding="utf-8") as output:
        json.dump(task, output)
    revision = aws("ecs", "register-task-definition", "--cli-input-json", "file://deployment-task.json")["taskDefinition"]["taskDefinitionArn"]
    aws("ecs", "update-service", "--cluster", cluster, "--service", service,
        "--task-definition", revision, "--desired-count", str(max(1, current["desiredCount"])))
    subprocess.run(["aws", "ecs", "wait", "services-stable", "--cluster", cluster,
                    "--services", service], check=True)
    deadline = time.monotonic() + 300
    while True:
        deployed = aws("ecs", "describe-services", "--cluster", cluster, "--services", service)["services"][0]
        primary = next((item for item in deployed["deployments"] if item["status"] == "PRIMARY"), None)
        state = primary.get("rolloutState") if primary else None
        if deployed["taskDefinition"] != revision or state == "FAILED":
            raise RuntimeError("Requested revision failed or rolled back; inspect ECS events and CloudWatch")
        if state == "COMPLETED" and deployed["runningCount"] >= deployed["desiredCount"]:
            break
        if time.monotonic() >= deadline:
            raise RuntimeError("Requested revision did not become healthy; inspect ECS events and CloudWatch")
        time.sleep(10)
    print(f"Verified {service}: {revision} ({image})")


if __name__ == "__main__":
    main()
