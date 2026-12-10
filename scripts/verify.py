#!/usr/bin/env python3
"""Carefull verification entry point."""
import pathlib
import sys
sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent))
from verification.cli import main

if __name__ == '__main__':
    sys.exit(main())
