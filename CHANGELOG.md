<!-- markdownlint-disable MD012 MD013 MD024 MD033 -->
# Changelog

All notable changes to this project will be documented in this file.

The format is based on [Keep a Changelog](http://keepachangelog.com/) and this project adheres to [Semantic Versioning](https://semver.org/)

## [Unreleased]

### Added

- The version is computed from git tags (`v0.0.1` -> `0.0.1`, branches -> e.g. `0.0.2-develop-SNAPSHOT`) by the maven-git-versioning-extension; `java -jar eccenca-reasoner.jar --version` prints it together with the commit.
- `--skolemize` for `reason` and `explain --output` replaces blank nodes in the output with stable, name-based UUID IRIs; `--skolem-base` sets their prefix (default `urn:uuid:`) and `--skolem-scope` separates the IRIs of different outputs.
- `--output` file names ending in `.gz` are written gzip-compressed.
- `--include-indirect` also applies to the `subdataproperty` generator; before, only direct data sub-properties were inferred.
- Tests for the command line (`reason`, `explain`, `validate-profile`, dispatch and exit codes) and for catalog and file handling.
- Tests for which reasoner infers each object property characteristic, which generators respect `--include-indirect`, which reasoner explains each `explain` mode, and which constructs each OWL 2 profile admits.

### Changed

- Argument parsing is strict: unknown arguments, non-boolean values for boolean options, unknown `--exclude-tautologies` modes and non-numeric `--max` values are errors instead of warnings or silent defaults.
- `--axiom-generators` accepts its generators as separate arguments as well as one quoted argument; before, everything after the first generator was ignored.
- A `--catalog` or `--input` file that does not exist is an error.
- Catalog entries map exactly one ontology IRI (no more prefix matching), relative paths are resolved against the catalog's directory, and catalog entries the input never imports no longer fail the run.
- `validate-profile --profile` prints the canonical profile name (`EL`, not `el`).
- `explain` rejects the `structural` reasoner, which reported wrong justifications for entailments and found no inconsistency or unsatisfiable class.
- `explain -M unsatisfiability` on an inconsistent ontology fails with a hint to use `-M inconsistency`, instead of crashing with `InconsistentOntologyException`.

### Fixed

- With `jfact`, the `classassertion` generator without `--include-indirect` produced nothing: JFact returns an empty node among an individual's direct types, which made the generator fail.
- The `objectpropertycharacteristic` generator never inferred transitivity: OWLAPI's generator only checks it for simple properties, and a transitive property is never simple.
- `--exclude-duplicate-axioms` missed asserted axioms that carry annotations, so they were written out as new inferences.
- `--include-indirect` wrote an unsatisfiable class as a subclass of every class; it now writes `C SubClassOf owl:Nothing`.
- `--reduce` removed both `SubClassOf` axioms between equivalent classes.
- `explain --axiom` could not name classes that are only declared in an imported ontology.
- Catalog files are parsed with DOCTYPE declarations disabled (XXE).
- Non-N-Triples output (e.g. Turtle) could lose lines of multi-line literals that start with `#`.
- `elk_emr`: buffering modes were swapped, and the reasoner left a helper ontology in the manager and renamed an anonymous input ontology.

- Initial version
