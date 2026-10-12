<!-- markdownlint-disable MD012 MD013 MD024 MD033 -->
# Changelog

All notable changes to this project will be documented in this file.

The format is based on [Keep a Changelog](http://keepachangelog.com/) and this project adheres to [Semantic Versioning](https://semver.org/)

## [Unreleased]

### Added

- `mvn package` writes a CycloneDX SBOM of the bundled libraries (`target/eccenca-reasoner.cdx.json`), which `task check:trivy` scans as well: libraries without Maven metadata are invisible to a scan of the shaded jar.

## [0.0.2] 2026-10-12

### Fixed

- `reason` was quadratic in the number of inferred axioms: OWLAPI's `InferredOntologyGenerator.fillOntology` and the annotation-ignoring duplicate check scanned all axioms of a type for each inferred axiom (5,000 individuals with 9 inferred types each: 100 s, now 1.5 s).
- `explain -M unsatisfiability` copied the whole ontology once per unsatisfiable class; it now explains all of them on one module (1,000 classes in a 400,000-axiom ontology: did not finish in 5 minutes, now 13 s). The explanations are the same.
- `explain` logged every axiom examined by OWLAPI's module extractor at INFO level, gigabytes of stderr for large ontologies (which the cmem plugin reads into memory).
- `--reasoner elk_emr` only used classes of the input ontology itself, not of its imports, as fillers of the materialized expressions. In the cmem plugin the input is the data graph that imports the ontology, so inferred expressions over the ontology's classes were missing.
- `--reasoner elk_emr` created a helper class for every class and every object property, including properties used only between individuals, which can't occur in an inferred expression (2,000 individuals with 200 such properties: 52 s and 4.2 GB, now 13 s and 0.7 GB). It also reclassified after each property and gave every helper class an unused label.

### Changed

- `--reduce` skips the reasoner when the output has no SubClassOf axioms between named classes (e.g. only class and property assertions), and otherwise computes the class hierarchy without the individuals, unless class axioms refer to individuals. It used to build a reasoner over the whole output (JFact, 20,000 individuals: 25 of 60 s).
- The output is streamed to the file instead of being built in memory first, which roughly halves the peak memory for large outputs.
- `--skolemize` keeps only the triples involving blank nodes in memory; it writes a temporary N-Triples file next to the output and reads it twice.

## [0.0.1] 2026-10-08

- Initial version
