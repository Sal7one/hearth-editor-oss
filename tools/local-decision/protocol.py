"""Bounded data-only handoff. The editor alone owns saved operations."""
from __future__ import annotations

import hashlib
import json
import math
import re
from dataclasses import dataclass
from pathlib import Path
from typing import Any

MAX_REQUEST_BYTES = 32768
ID = re.compile(r"[A-Za-z0-9._:-]{1,128}\Z")


def no_duplicates(pairs):
    result = {}
    for key, value in pairs:
        if key in result:
            raise ValueError(f"duplicate JSON key: {key}")
        result[key] = value
    return result


def load_json(path: Path, limit: int = MAX_REQUEST_BYTES) -> Any:
    if path.stat().st_size > limit:
        raise ValueError(f"JSON exceeds {limit} bytes")
    return json.loads(path.read_text(encoding="utf-8"), object_pairs_hook=no_duplicates,
                      parse_constant=lambda value: (_ for _ in ()).throw(ValueError("nonfinite JSON")))


def identifier(value: Any, name: str) -> str:
    if not isinstance(value, str) or not ID.fullmatch(value):
        raise ValueError(f"invalid {name}")
    return value


def text(value: Any, name: str, limit: int) -> str:
    if not isinstance(value, str) or not value.strip() or len(value) > limit or '\x00' in value:
        raise ValueError(f"invalid {name}")
    return value


@dataclass(frozen=True)
class Request:
    request_id: str
    project_id: str
    base_revision: str
    instruction: str
    context: dict
    candidates: tuple[tuple[str, str], ...]
    abstain_id: str
    image_path: Path | None
    request_sha256: str

    @classmethod
    def read(cls, path: Path) -> 'Request':
        data = load_json(path)
        allowed = {'schemaVersion', 'requestId', 'projectId', 'baseRevision', 'instruction',
                   'context', 'candidates', 'abstainCandidateId', 'imagePath'}
        if not isinstance(data, dict) or set(data) - allowed or data.get('schemaVersion') != 1:
            raise ValueError('unsupported request schema or fields')
        candidates = data.get('candidates')
        if not isinstance(candidates, list) or not 2 <= len(candidates) <= 20:
            raise ValueError('2 to 20 candidates required')
        parsed = []
        for candidate in candidates:
            if not isinstance(candidate, dict) or set(candidate) != {'id', 'description'}:
                raise ValueError('candidate contains executable or unknown fields')
            parsed.append((identifier(candidate['id'], 'candidate ID'),
                           text(candidate['description'], 'candidate description', 384)))
        ids = [x[0] for x in parsed]
        if len(set(ids)) != len(ids):
            raise ValueError('duplicate candidate ID')
        abstain = identifier(data.get('abstainCandidateId', 'keep_current'), 'abstain ID')
        if abstain not in ids:
            raise ValueError('explicit abstention candidate required')
        context = data.get('context', {})
        if not isinstance(context, dict) or len(json.dumps(context, ensure_ascii=False)) > 8192:
            raise ValueError('context must be a bounded object')
        image = data.get('imagePath')
        image_path = None
        if image is not None:
            text(image, 'image path', 4096)
            if '://' in image:
                raise ValueError('remote image URLs are refused')
            image_path = Path(image).expanduser()
            if not image_path.is_absolute():
                image_path = path.parent / image_path
            if image_path.is_symlink() or not image_path.is_file():
                raise ValueError('image must be an ordinary local file')
            image_path = image_path.resolve()
        canonical = json.dumps(data, ensure_ascii=False, sort_keys=True, separators=(',', ':')).encode()
        return cls(identifier(data.get('requestId'), 'request ID'),
                   identifier(data.get('projectId'), 'project ID'),
                   identifier(data.get('baseRevision'), 'base revision'),
                   text(data.get('instruction'), 'instruction', 4096), context, tuple(parsed),
                   abstain, image_path, hashlib.sha256(canonical).hexdigest())

    def state(self) -> dict:
        return {'instruction': self.instruction, 'editorContext': self.context}


def result(request: Request, scores: dict[str, float], backend: dict, score_kind: str,
           elapsed_ms: float, minimum_score: float, minimum_margin: float, image_sha256: str | None = None) -> dict:
    ids = [candidate[0] for candidate in request.candidates]
    if set(scores) != set(ids) or any(not math.isfinite(x) for x in scores.values()):
        raise ValueError('model returned an unknown/missing candidate or nonfinite score')
    if score_kind == 'probability':
        if any(x < 0 or x > 1 for x in scores.values()) or abs(sum(scores.values()) - 1) > 0.001:
            raise ValueError('invalid probability distribution')
    elif score_kind == 'cosine_similarity':
        if any(x < -1.0001 or x > 1.0001 for x in scores.values()):
            raise ValueError('invalid cosine score')
    else:
        raise ValueError('unknown score kind')
    ranked = sorted(ids, key=lambda candidate: scores[candidate], reverse=True)
    selected = ranked[0]
    margin = scores[selected] - scores[ranked[1]]
    reason = None
    if selected == request.abstain_id:
        reason = 'model selected keep-current/clarification candidate'
    elif scores[selected] < minimum_score or margin < minimum_margin:
        reason = 'experimental score or margin policy requires manual choice'
    return {'schemaVersion': 1, 'requestId': request.request_id, 'projectId': request.project_id,
            'baseRevision': request.base_revision, 'requestSha256': request.request_sha256,
            'imageSha256': image_sha256, 'backend': backend, 'scoreKind': score_kind,
            'ranked': [{'candidateId': candidate, 'score': scores[candidate]} for candidate in ranked],
            'selectedCandidateId': None if reason else selected, 'abstentionReason': reason,
            'selectionPolicy': {'minimumScore': minimum_score, 'minimumMargin': minimum_margin,
                                'editingDomainCalibrated': False},
            'elapsedMs': elapsed_ms, 'automaticallyApplied': False}
