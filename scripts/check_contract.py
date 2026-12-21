"""Check inline OpenAPI request and response examples with the standard library."""

import argparse
import json
import re
from datetime import datetime
from pathlib import Path

CONTRACT = Path(__file__).resolve().parents[1] / "docs" / "openapi.yaml"
FIELD_TYPES = {"integer": (int,), "number": (int, float), "boolean": (bool,), "string": (str,)}


def check_example(schema, example):
    properties = schema["properties"]
    if not isinstance(example, dict) or not set(schema.get("required", [])) <= example.keys() <= properties.keys():
        raise ValueError("example fields must satisfy required and declared properties")

    if len(example) < schema.get("minProperties", 0):
        raise ValueError("example has too few properties")
    for name, value in example.items():
        field = properties[name]
        if value is None and field.get("nullable"):
            continue
        if field["type"] == "object":
            check_example(field, value)
            continue
        if field["type"] == "array" and isinstance(value, list):
            for item in value:
                check_example({"properties": {"item": field["items"]}}, {"item": item})
            continue
        if type(value) not in FIELD_TYPES.get(field["type"], ()):
            raise ValueError(f"{name}: unexpected type")
        if "minimum" in field and value < field["minimum"]:
            raise ValueError(f"{name}: below minimum")
        if "maximum" in field and value > field["maximum"]:
            raise ValueError(f"{name}: above maximum")
        if "enum" in field and value not in field["enum"]:
            raise ValueError(f"{name}: unexpected value")
        if isinstance(value, str):
            if len(value) < field.get("minLength", 0):
                raise ValueError(f"{name}: below minimum length")
            if "maxLength" in field and len(value) > field["maxLength"]:
                raise ValueError(f"{name}: above maximum length")
            if "pattern" in field and re.search(field["pattern"], value) is None:
                raise ValueError(f"{name}: pattern mismatch")
        if field.get("format") == "date-time":
            timestamp = datetime.fromisoformat(value.replace("Z", "+00:00"))
            if timestamp.utcoffset() is None:
                raise ValueError(f"{name}: missing UTC offset")

    if "from" in example and "to" in example:
        start = datetime.fromisoformat(example["from"].replace("Z", "+00:00"))
        end = datetime.fromisoformat(example["to"].replace("Z", "+00:00"))
        if start >= end:
            raise ValueError("from must precede to")


def collect_examples(spec):
    examples = {}
    operation_ids = set()
    for path, operations in spec["paths"].items():
        for method, operation in operations.items():
            try:
                operation_id = operation["operationId"]
                if operation_id in operation_ids:
                    raise ValueError(f"duplicate operationId {operation_id}")
                operation_ids.add(operation_id)
                parameters = {
                    item["name"] for item in operation.get("parameters", [])
                    if item["in"] == "path" and item["required"] is True
                }
                if parameters != set(re.findall(r"\{([^{}]+)\}", path)):
                    raise ValueError("invalid path parameters")
                request = operation.get("requestBody", {}).get("content", {}).get("application/json")
                if request is not None:
                    check_example(request["schema"], request["example"])
                if not any(status.startswith("2") for status in operation["responses"]):
                    raise ValueError("missing success response")
                for status, response in operation["responses"].items():
                    body = response.get("content", {}).get("application/json")
                    if body is None:
                        if status == "200" and response.get("content", {}).get("image/jpeg", {}).get("schema") == {"type": "string", "format": "binary"}:
                            continue
                        if status.startswith("2") and status not in ("204", "205"):
                            raise ValueError("missing success JSON example")
                        continue
                    # OpenAPI error examples are optional; validate every example that exists.
                    if "example" in body:
                        check_example(body["schema"], body["example"])
                    elif status.startswith("2"):
                        raise ValueError("missing success JSON example")
                    # Preserve the existing --examples output: one success example per operation.
                    if status.startswith("2"):
                        examples.setdefault(operation_id, body["example"])
            except (KeyError, TypeError, ValueError) as error:
                raise SystemExit(f"{method.upper()} {path}: {error}") from error

    if not operation_ids:
        raise SystemExit("No operations in contract")
    return examples


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--examples", action="store_true", help="Print verified examples as JSON")
    args = parser.parse_args()
    spec = json.loads(CONTRACT.read_text(encoding="utf-8"))
    examples = collect_examples(spec)
    if args.examples:
        print(json.dumps(examples, ensure_ascii=False, indent=2))
    else:
        count = sum(len(operations) for operations in spec["paths"].values())
        print(f"Verified {count} API operations including {len(examples)} with JSON success examples")


if __name__ == "__main__":
    main()
