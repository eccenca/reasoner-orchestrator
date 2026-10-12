<!-- markdownlint-disable MD012 MD013 MD024 MD033 -->
# Changelog

All notable changes to this project will be documented in this file.

The format is based on [Keep a Changelog](http://keepachangelog.com/) and this project adheres to [Semantic Versioning](https://semver.org/)

## [Unreleased]

### Fixed

- `reason` was quadratic in the number of inferred axioms: OWLAPI's `InferredOntologyGenerator.fillOntology` and the annotation-ignoring duplicate check scanned all axioms of a type for each inferred axiom (5,000 individuals with 9 inferred types each: 100 s, now 1.5 s).

### Changed

- The output is streamed to the file instead of being built in memory first, which roughly halves the peak memory for large outputs.
- `--skolemize` keeps only the triples involving blank nodes in memory; it writes a temporary N-Triples file next to the output and reads it twice.

## [0.0.1] 2026-10-08

- Initial version
