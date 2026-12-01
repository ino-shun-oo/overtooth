"""Read explicit device profile plugins and evaluate offline capability reports."""

import argparse
from dataclasses import dataclass
import json
from pathlib import Path
import re
import tomllib

BUILTINS = Path(__file__).with_name("profiles")
IDENTIFIER = re.compile(r"[a-z0-9][a-z0-9._-]{0,79}")
DUPLEX_BASE = frozenset({"a2dp.sink", "hfp.hf", "pcm.stereo", "pcm.concurrent"})
VOICE_RATES = frozenset({"hfp.uplink.8000", "hfp.uplink.16000"})


@dataclass(frozen=True)
class Profile:
    id: str
    model: str
    soc: str
    backend: str
    revisions: frozenset[str]
    declared: frozenset[str]
    update_path: str

    @property
    def identity(self):
        return self.model, self.soc, self.backend


@dataclass(frozen=True)
class ProbeReport:
    model: str
    soc: str
    backend: str
    revision: str
    evidence: str
    observed: frozenset[str]

    @property
    def identity(self):
        return self.model, self.soc, self.backend


def document(path, keys):
    with path.open("rb") as file:
        data = tomllib.load(file)
    if set(data) != keys | {"schema"} or type(data["schema"]) is not int or data["schema"] != 1:
        raise ValueError(f"{path.name}: unexpected profile schema or fields")
    return data


def string(data, name, pattern=None, *, allow_empty=False):
    value = data[name]
    if (not isinstance(value, str) or value != value.strip() or not value and not allow_empty
            or len(value) > 160 or pattern and not pattern.fullmatch(value)):
        raise ValueError(f"Invalid {name}")
    return value


def values(data, key, *, identifiers=False):
    items = data[key]
    if not isinstance(items, list) or any(
        not isinstance(item, str) or not item or item != item.strip()
        or len(item) > 160 or identifiers and not IDENTIFIER.fullmatch(item)
        for item in items
    ):
        raise ValueError(f"Invalid {key}")
    result = frozenset(items)
    if len(result) != len(items):
        raise ValueError(f"Duplicate value in {key}")
    return result


def load_profiles(plugins=()):
    ids, profiles = set(), {}
    fields = {"id", "model", "soc", "backend", "revisions", "declared", "update_path"}
    for path in (*sorted(BUILTINS.glob("*.toml")), *plugins):
        data = document(path, fields)
        profile = Profile(
            string(data, "id", IDENTIFIER), string(data, "model"), string(data, "soc"),
            string(data, "backend", IDENTIFIER), values(data, "revisions"),
            values(data, "declared", identifiers=True), string(data, "update_path"),
        )
        if profile.id in ids or profile.identity in profiles:
            raise ValueError(f"{path.name}: duplicated profile id or hardware identity")
        ids.add(profile.id)
        profiles[profile.identity] = profile
    return profiles


def load_probe(path):
    fields = {"model", "soc", "backend", "revision", "evidence", "observed"}
    data = document(path, fields)
    evidence = string(data, "evidence")
    if evidence not in {"synthetic", "hardware"}:
        raise ValueError("Invalid evidence type")
    return ProbeReport(
        string(data, "model", allow_empty=True), string(data, "soc", allow_empty=True),
        string(data, "backend", IDENTIFIER), string(data, "revision", allow_empty=True),
        evidence, values(data, "observed", identifiers=True),
    )


def assess(profiles, probe):
    profile = profiles.get(probe.identity)
    revision = probe.revision
    if profile is None:
        return {"status": "unknown-device", "qualified": [], "duplex": "unverified"}
    if not revision or profile.revisions and revision not in profile.revisions:
        return {
            "profile": profile.id, "status": "unverified-revision",
            "qualified": [], "duplex": "unverified",
        }

    qualified = profile.declared & probe.observed
    eligible = DUPLEX_BASE <= qualified and bool(VOICE_RATES & qualified)
    duplex = {"synthetic": "simulated", "hardware": "observed"}[probe.evidence] if eligible else "unverified"
    return {
        "profile": profile.id,
        "status": "matched",
        "evidence": probe.evidence,
        "qualified": sorted(qualified),
        "untested_declarations": sorted(profile.declared - probe.observed),
        "unrecognized_observations": sorted(probe.observed - profile.declared),
        "update_path": profile.update_path,
        "duplex": duplex,
    }


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--plugin", type=Path, action="append", default=[])
    parser.add_argument("--probe", type=Path, required=True)
    args = parser.parse_args()
    try:
        result = assess(load_profiles(args.plugin), load_probe(args.probe))
    except (OSError, ValueError) as error:
        parser.exit(1, f"{error}\n")
    print(json.dumps(result, indent=2))


if __name__ == "__main__":
    main()
