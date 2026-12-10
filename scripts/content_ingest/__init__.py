"""Offline content ingestion for the Carefull RAG index.

Turns approved public sources into JSONL records that carry their source
metadata (publisher, dataset, license, dates). Nothing here runs inside the
app, and no personal data is read or written.
"""
