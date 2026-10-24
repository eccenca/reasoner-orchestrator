<!-- markdownlint-disable MD012 MD013 MD024 MD033 -->
# Changelog

All notable changes to this project will be documented in this file.

The format is based on [Keep a Changelog](http://keepachangelog.com/) and this project adheres to [Semantic Versioning](https://semver.org/)

## [Unreleased]

### Added

- Option `--timeout <minutes>` for every command: a command that doesn't finish within the time limit stops with an error and exit code 3, whatever the reasoner is doing. Without it, there is no limit, as before.
- Option `--local-imports-only` for `reason`, `explain` and `validate-profile`: an import that is neither in the catalog nor a local file is an error, instead of being fetched from its IRI (e.g. from the web), so the input can't make the reasoner send requests to arbitrary addresses.

### Changed

- `reason` adds the inferred axioms to the output all at once instead of one by one, and with `--exclude-tautologies all` decides class assertions and subclass axioms of named classes without asking HermiT for each: on 200,000 individuals of one class (1.8 million class assertions) `reason` with HermiT took 35 seconds, now 25, and on 40,000 individuals in a tree of classes 22.5 → 19.4 seconds (HermiT) and 8.8 → 5.9 seconds (JFact). The output is the same.
- `--skolemize` replaces the blank nodes while the output is written, instead of writing a temporary N-Triples file next to the output and reading it twice: it no longer needs disk space beyond the output (for a `.gz` output, the temporary file wasn't compressed), and takes less time: an output of 970,000 triples, 790,000 of them with blank nodes (`elk_emr` with indirect existential restrictions), took 15.1 seconds with `--skolemize`, now 11.4 (9.9 without), and 200,000 individuals of one class with HermiT took 32 seconds, now 27 (25 without). It needs the same memory. The IRIs are the same; the triples with replaced blank nodes now come at the end of the output.
- `reason --reduce` uses the class hierarchy the reasoning step computed, if the reduce step uses the same reasoner (`elk`, `hermit` or `jfact`) and there are no anonymous superclasses to reduce. It used to classify the input a second time: HermiT on wine and food takes 30–45% less time (food: 6.9 s → 3.8 s), ELK on the Gene Ontology 15%.
- `reason`: an error of the reasoner while generating axioms ends the run with an error (exit code 1). It used to be logged as a warning, and the output, written as if successful, lacked the axioms of that generator. Only a generator the reasoner doesn't support (e.g. `propertyassertion` with ELK) is still skipped with a warning.
- `task tool:trivy` and the GitLab CI install Trivy and Task from their release archives, checked against the release's checksums, whose own checksum is pinned. They used to run install scripts from the web, Trivy's from its `main` branch.
- The jar no longer contains the six jars that HermiT's OSGi bundle embeds (about 1 MB): Java never loads classes from a jar inside a jar, and the same libraries are in it unpacked.
- The jar no longer contains Axiom and the libraries it needs (woodstox-core-asl, stax2-api, jaxen and three Geronimo specs): HermiT used it only for `rdf:XMLLiteral` values, and now uses the JDK. The libraries the reasoners need are updated within or across their major versions: commons-cli 1.4 → 1.11.0, commons-logging 1.1.3 → 1.4.0, joda-time 2.9.7 → 2.15.0 and RoaringBitmap 0.6.32 → 1.6.25.
- The jar contains the licenses of the libraries it bundles, which the LGPL, the Apache License and others require to be passed on with them: `META-INF/THIRD-PARTY.txt` lists each library with its license, `META-INF/licenses/` has the license texts, and `META-INF/third-party/` the license and notice files of the libraries' own jars. Shading used to overwrite these files with each other, so the jar had one arbitrary library's `LICENSE` and `NOTICE`.

### Fixed

- `--reasoner jfact` gave wrong and incomplete results, which differed between runs. It now uses JFact 5.0.4-eccenca.7, a fork of JFact 5.0.3 with fixes, from the repository in `lib/` (see `lib/README.md`). JFact no longer misses subsumptions (e.g. `giraffe SubClassOf vegetarian`) or the equivalence of two classes with the same definition, no longer infers wrong subsumptions with datatype restrictions (e.g. pizza's `HighCaloriePizza` and `LowCaloriePizza` both equivalent to `Pizza`), no longer takes equal numbers of different datatypes (e.g. `"3"^^xsd:int` and `"3"^^xsd:integer`) for different values, which made consistent ontologies inconsistent, gives the same result in every run, takes the same time in every run (wine took between 5 seconds and many minutes, food up to 95 seconds; now both about 5 seconds), and accepts `owl:rational` literals such as `"5/8"^^owl:rational` instead of failing. It also no longer takes time quadratic in the number of individuals: 40,000 individuals that only have types took 4 minutes, now 9 seconds; 20,000 pizzas linked to their toppings didn't finish in 30 minutes, now take 51 seconds (HermiT 4.5 minutes); 200,000 individuals of one class didn't finish in 5 minutes, now take 4 minutes. It no longer fails with a `ConcurrentModificationException` when it merges two individuals, one of which is the other's property value, or with an `UnreachableSituationException` on a subclass of a nominal that has another superclass and an instance. It no longer misses types of an individual that the ontology uses as a nominal (e.g. in `p value i1`), or individuals that are the same when its model had merged them into a third one, and the direct superclasses of `owl:Nothing` no longer include classes that have subclasses.
- `--reasoner hermit` gave wrong and incomplete results, which could differ between runs, and crashed on some ontologies. It now uses HermiT 1.4.6.519-eccenca.4, a fork of HermiT 1.4.5.519 with fixes, from the repository in `lib/` (see `lib/README.md`). HermiT no longer gives individuals types that aren't entailed (from a merge with another individual that depends on a choice), no longer misses types, also asserted ones, depending on hash order, no longer gives `owl:Thing` as a direct type next to an individual's real ones, and no longer misses individuals that are the same (`owl:sameAs`). It no longer crashes on a union that simplifies to an empty one: an ontology stating that `owl:Thing` is empty is inconsistent, and e.g. `A SubClassOf p some (owl:Nothing or (q some owl:Nothing))` only makes `A` unsatisfiable (a workaround in this unreleased version reported that one as an error). Realisation is about 10 times faster with many individuals (40,000 individuals in a tree of 1,023 classes: 4.5 minutes → 22 seconds). With individuals linked by properties, the running time no longer grows quadratically with their number, and it is the same in every run: `reason` with class assertions on pizzas linked to their toppings took 6 minutes for 100 pizzas, and the consistency check of 400 took between 40 seconds and 16 minutes, depending on the run; now `reason` takes 1.5 seconds for 100 pizzas and 4.5 minutes for 20,000, with the same output as JFact. HermiT now starts its tests from a model of the individuals that it builds once, instead of building it again for every test, and settles most possible types of the individuals with a few models instead of a test for each. HermiT used to process the same ontology in a different order in every run. It no longer drops an attribute of an `rdf:XMLLiteral` value that comes after another in the opposite of the canonical order (`a="2"` in `<a b="1" a="2"/>`), or turns characters outside the Basic Multilingual Plane (e.g. emoji) in it into question marks. Its version is given as 1.4.6.519, not 1.4.1.513.
- An input with an empty `owl:unionOf` or `owl:intersectionOf` list, which OWL 1 allowed but OWL 2 doesn't, ended with a bare `NullPointerException` ("operands cannot be null or empty") from OWLAPI's parser (owlcs/owlapi#951). It now fails with an error that names the cause and the replacement (`owl:Nothing` for an empty union, `owl:Thing` for an empty intersection).
- Names of axiom generators, reasoners, modes and options were lower-cased with the JVM's default locale: with a Turkish one, e.g. `-A InverseObjectProperties` was an unknown generator (a dotless "ı"). They are now compared independently of the locale.
- `--skolemize` failed with a StackOverflowError on long RDF lists, e.g. an `owl:oneOf` with more than about 6,000 elements. The IRIs it generates are unchanged.
- `--skolemize` could give blank nodes in different reference cycles (e.g. anonymous individuals that refer to each other) the same IRI, so the output stated something the input does not. They now get distinct IRIs. The README now explains that the IRIs of such blank nodes are random.
- An input with the extension `.owl` (or `.xml`, or one naming no format) that isn't RDF/XML failed to load, e.g. OWL/XML or functional syntax as Protégé can save it. It is now read in the format OWLAPI detects. A broken RDF/XML file still gets RDF/XML's error, rather than one per format tried.
- `explain` copied labels, literals and IRIs into the Markdown as they are, so e.g. a label with `[`, `*` or a line break, a literal containing a Markdown link, or an IRI with an unbalanced parenthesis broke the explanation's formatting. They are now escaped. Axioms that Manchester syntax breaks into two lines are now one line, so they stay in the tree.
- A Turtle input (`.ttl`) lost the backslash of escapes in strings: OWLAPI's Turtle parser read `"a\nb"` as `"anb"`, and likewise `\t`, `\r`, `\b`, `\f` and `\U`, so such literals came out changed, e.g. in `explain --output`. Turtle is now read with RDF4J's parser, which OWLAPI also includes.
- `explain --axiom` couldn't name an entity by a label with spaces: a name in single quotes, as Manchester syntax writes such names (`'Vegetarian Pizza'`), wasn't resolved.
- `reason` with the `subclass` generator stated `owl:Nothing SubClassOf owl:Nothing` (unless tautologies were excluded) when the input mentions `owl:Nothing`: OWLAPI's generator of direct subclasses states it for every unsatisfiable class, `owl:Nothing` included. With `--include-indirect true`, it was already left out.
- An unknown `--reasoner` or `--reduce-reasoner`, and `explain --reasoner structural`, were only rejected after loading the input, which can take long. `--reduce-reasoner` without `--reduce` was ignored; it is now an error.
- When reasoning failed, `reason` didn't dispose of the reasoner.
- `explain -M inconsistency --reasoner jfact` failed with a `TimeOutException` on all but tiny ontologies, consistent or not: the explanation library's reasoners got a time limit of 0 ms, which HermiT ignores but JFact enforces. There is no time limit now, as for the other modes.
- Outputs said "Generated by the OWL API (version …)" with the version of eccenca-reasoner instead of OWLAPI's, and ELK gave eccenca-reasoner's name and version as its own (e.g. in error messages): in the jar, they read them from its manifest. They now get their own there.

## [0.0.3] 2026-10-14

### Changed

- `validate-profile` checks what OWL 2 requires of the RDF graph itself, which OWLAPI's lenient parser hides: exactly one ontology header per document and a declaration of every class, property and datatype. A graph violating this is only OWL 2 Full, with the reason logged as a warning; such graphs used to be reported as DL.
- `--reduce` also removes redundant anonymous superclasses, as ROBOT's `reduce` does, e.g. the existential restrictions of `--reasoner elk_emr`: an inferred `A ⊑ p some B` next to `A ⊑ p some C` with `C ⊑ B`, next to `A ⊑ D` with `D ⊑ p some B`, or next to the input's `A ⊑ q some B` with `q ⊑ p`. It used to keep all of them. An edge is only redundant through a superclass stated in the input or the output, as in ROBOT, and a named superclass only through another named class, so inferred classifications such as `American ⊑ CheeseyPizza` are kept.
- `reason` declares the object and data properties the output uses, so the output can be loaded on its own: an undeclared property made a property assertion or sub-property axiom read as an annotation.
- `explain` shows each justification as a tree, as ROBOT does: an axiom is indented under the axiom it builds on. It used to be a flat, alphabetically sorted list.
- With ELK, the log (stderr) lists the constructs ELK ignores because it doesn't support them, with their number of occurrences ("Potential incompleteness due to occurrences of HasKey"), so it is clear when and why a result may be incomplete. ELK used to log only that the result may be incomplete.
- Each axiom of an RDF output gets its own blank nodes. Axioms sharing a class expression (e.g. the restrictions `elk_emr` infers) shared one blank node; OWL 2's mapping to RDF allows that, but in a triple store, removing or changing one axiom's triples then changed the others.

### Fixed

- `--reduce` only used the output's own `SubClassOf` axioms to find redundant ones, so with `--include-indirect true` it kept inferred indirect edges like `A ⊑ C` when the input asserts `A ⊑ B` and `B ⊑ C`. It now uses the class hierarchy of the input and the output, and gives the same result as ROBOT's `reason`, `reduce` and `unmerge`.
- `--reduce` with the `structural` reasoner removed nothing: that reasoner considers every told superclass direct, including the redundant edges being reduced.
- `--reduce` failed with JFact on some ontologies ("Non simple role used as simple"): it also classified the output's inferred property characteristics together with the input. It now only adds the output's class axioms.
- `--axiom-generators ObjectPropertyCharacteristic` inferred transitivity of simple properties that are only vacuously transitive (no chain of them can exist, e.g. pizza's `isToppingOf` with JFact). Together with the ontology, such an output is not OWL 2 DL when the property is also functional or asymmetric. Transitivity is now only inferred for properties that are non-simple anyway.
- With `--include-indirect false`, `ClassAssertion` only gave one of several equivalent direct types (e.g. `DryWhiteWine` but not the equivalent `WhiteTableWine`); it now gives all of them, as ROBOT does.
- `--axiom-generators DisjointClasses` with the `structural` reasoner gave `X disjointWith owl:Thing` ("X is empty", wrong) for classes it reported disjoint with themselves, annotated with an OWLAPI comment. Only the disjointness of two different classes is given now, and none with `owl:Nothing`.
- `ObjectPropertyDomain`, `ObjectPropertyRange`, `SubObjectProperty` and `SubDataProperty` gave tautologies (`owl:Thing` as domain or range, `owl:topObjectProperty` or `owl:topDataProperty` as super-property) unless tautologies or `owl:Thing` were excluded.
- `--reasoner hermit` crashed with a `NullPointerException` on an ontology stating that `owl:Thing` is empty (`owl:Thing SubClassOf owl:Nothing`, a bug in HermiT 1.4.5.519); the ontology is now reported as inconsistent, and `explain -M inconsistency` gives that axiom.
- `explain -M entailment` with ELK reported "No explanations found" for an axiom type ELK can't check (e.g. `SubObjectPropertyOf`): ELK answers "not entailed". Such an axiom is now rejected with an error.
- `explain --axiom` did not recognise the IRI fragment of an entity with an `rdfs:label` (e.g. pizza's `AmericanHot`, labelled only in Portuguese). Names are labels or IRI fragments, as in ROBOT.

### Added

- Axiom generators `SameIndividual` (`owl:sameAs` between individuals the reasoner finds identical, e.g. through inverse functional properties or keys) and `DataPropertyDomain` (the domains of data properties, like `ObjectPropertyDomain` for object properties). Neither is in OWLAPI or ROBOT; both need HermiT or JFact.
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
