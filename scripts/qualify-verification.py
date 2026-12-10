#!/usr/bin/env python3
"""Qualification entry point; acceptance belongs to verification.evidence.

No qualification is conferred by this front end. The evidence implementation
must validate real runs, independent reviews and report bindings first.
"""
import argparse
import pathlib
import sys

# Isolated Python (-I) omits the script directory from sys.path.
sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent))
from verification import evidence


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    sub = parser.add_subparsers(dest='command', required=True)
    for name in ('check', 'activate'):
        command = sub.add_parser(name)
        command.add_argument('document', type=pathlib.Path)
    args = parser.parse_args(argv)
    try:
        raw = args.document.read_text(encoding='utf-8')
        document = evidence.strict_json(raw)
        if not isinstance(document, dict):
            raise evidence.InvalidEvidence('qualification document must be an object')
        name = 'check_qualification' if args.command == 'check' else 'activate_qualification'
        operation = getattr(evidence, name, None)
        if operation is None:
            raise evidence.InvalidEvidence('qualification validation is not implemented')
        context = {'document_path': str(args.document.resolve()),
                   'store': str(args.document.resolve().parent),
                   'validate_receipt': evidence.validate_receipt,
                   'validate_decision': getattr(evidence, 'validate_decision', None),
                   'validate_baseline': getattr(evidence, 'validate_qualification_baseline', None)}
        result = operation(document, context)
        if not isinstance(result, dict) or result.get('valid') is not True:
            raise evidence.InvalidEvidence('qualification did not return a validated result')
        print(evidence.canonical(result).decode('utf-8'))
        return 0
    except (evidence.InvalidEvidence, OSError, UnicodeError) as exc:
        print('UNQUALIFIED: ' + str(exc), file=sys.stderr)
        return 3


if __name__ == '__main__':
    sys.exit(main())
