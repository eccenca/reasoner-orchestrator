# Reasoner Orchestrator

A lightweight JAR for OWL reasoning (with EMR support) and explanation, using OWLAPI 5.
No CLI framework - just `java -jar` with hand-parsed arguments and sub-commands.

## Usage

The first token selects the operation (`reason`, `explain`, or `validate-profile`):

```
java -jar reasoner-orchestrator.jar reason  --input <file> [--reasoner <name>] [options] --output <file>
java -jar reasoner-orchestrator.jar explain --input <file> [--reasoner <name>] [-M <mode>] [options] --explanation <file.md>
java -jar reasoner-orchestrator.jar validate-profile --input <file> [--catalog <file>] [--profile <name>]
java -jar reasoner-orchestrator.jar --version
```

> **Backwards compatibility:** the old style with a leading `--reason` marker flag
> (`java -jar reasoner-orchestrator.jar --reason --input ...`) still works. If the first token is a
> flag rather than a sub-command, the whole invocation is treated as a `reason` call.

Arguments are parsed strictly: an unknown argument, a malformed value (e.g. `--max abc`,
`--include-indirect yes`, `--exclude-tautologies maybe`) or a missing `--input`/`--catalog`
file stops the run with an error instead of falling back to a default. Boolean options can be
passed bare (`--reduce`, meaning true) or with `true`/`false`.

Every command takes `--timeout <minutes>` (decimals allowed, e.g. `0.5`): if it doesn't finish
within that time, it stops with an error and exit code `3`, without writing its output. It stops
the whole process, so the limit holds whatever the reasoner is doing (HermiT and JFact check a time
limit of their own only at some points, ELK not at all), and also covers loading the input and
writing the output. Without `--timeout`, or with `0`, there is no limit.

Exit codes: `0` on success, `1` when a command fails (the exception is printed to stderr), `2`
for a missing or unknown command (usage is printed to stderr), `3` when `--timeout` stopped it.

## `reason`

The output ontology always contains only the (filtered) inferred axioms - your input ontology's own
asserted axioms are never modified or merged into it. There's no separate `reduce` command;
reduction is a trailing option on the same invocation (see `--reduce` below).

An unsatisfiable class gets `C SubClassOf owl:Nothing` in the output (with the `subclass`
generator), and the run continues; ROBOT's `reason` stops with an error instead. An inconsistent
ontology ends the run with an `InconsistentOntologyException` (exit code 1); `explain -M
inconsistency` shows why. The `structural` reasoner, which does no real reasoning, finds no
inconsistency and gives an empty result.

The output declares the object and data properties it uses, so it can be loaded on its own (an
undeclared property would make a property assertion read as an annotation); other entities are not
declared. Each axiom gets its own blank nodes for anonymous class and property expressions, also
where several axioms share an expression (e.g. the restrictions `elk_emr` infers), so that in a
triple store removing or changing one axiom's triples doesn't affect another axiom.

```
java -jar reasoner-orchestrator.jar reason --input <file> --reasoner <name> [options] --output <file>
```

### Options

- `--input <file>` or `-i <file>`: Input ontology file. **Required.** The format follows the
  extension, as for `--output`. Where that is RDF/XML (`.owl`, `.xml` and extensions naming no
  format), a file in another format is read in that format, e.g. OWL/XML, which Protégé can also
  save as `.owl`. A trailing `.gz` is decompressed.
- `--reasoner <name>` or `-r <name>`: Reasoner to use - see [Available Reasoners](#available-reasoners) below. Default: `elk`.
- `--axiom-generators <list>` or `-A <list>`: Space-separated list of axiom generators, as one quoted argument (`-A "subclass equivalentclass"`) or as separate arguments (`-A subclass equivalentclass`). Default: `subclass`. The generators (case-insensitive): `subclass`, `equivalentclass`, `disjointclasses`; `datapropertycharacteristic`, `equivalentdataproperties`, `subdataproperty`, `datapropertydomain`; `classassertion`, `propertyassertion`, `sameindividual`; `equivalentobjectproperty`, `inverseobjectproperties`, `objectpropertycharacteristic`, `subobjectproperty`, `objectpropertydomain`, `objectpropertyrange`. `sameindividual` (`owl:sameAs`, e.g. through inverse functional properties or keys) and `datapropertydomain` are not in OWLAPI or ROBOT; both need `hermit` or `jfact`. A generator the reasoner doesn't support is skipped with a warning in the log: with `elk` and `elk_emr`, these are `disjointclasses`, `propertyassertion`, `inverseobjectproperties`, `objectpropertydomain` and `objectpropertyrange`. Any other error of the reasoner while generating axioms ends the run with an error (exit code 1), since the result would be incomplete.
- `--include-indirect true/false`: Include indirect axioms: all superclasses, types and
  super-properties instead of only the direct ones. Applies to `SubClass`, `ClassAssertion`,
  `SubObjectProperty` and `SubDataProperty`; the other generators are not affected. Default: `false`.
- `--exclude-duplicate-axioms true/false`: Drop inferred axioms already asserted in the input ontology. Default: `true`.
- `--exclude-owl-thing true/false`: Drop inferred axioms referencing `owl:Thing`. Default: `true`.
- `--exclude-tautologies <mode>`: `false` | `true` | `structural` | `all` (`all` is a synonym for `true`). Default: `false`.
- `--exclude-external-entities true/false`: Drop inferred axioms that reference entities appearing neither in the input ontology nor in anything it imports. Entities from imported ontologies count as internal and are kept. Default: `false`.
- `--catalog <file>`: `catalog-v001.xml`-style catalog file for resolving imports. Each entry maps one ontology IRI exactly; relative paths are resolved against the catalog's directory. Every entry is loaded up front, so list only the input's imports closure (as the cmem plugin does); unused entries cost load time and memory. An import that is neither in the catalog nor a local file is fetched from its IRI, e.g. from the web; an import that can't be loaded is an error.
- `--local-imports-only`: An import that is neither in the catalog nor a local file is an error, without any request. Without this option, such an import is fetched from its IRI, e.g. from the web, and a host that doesn't answer fails the run only after about 20 seconds. Use it where the input must not make the reasoner fetch arbitrary IRIs, e.g. on a server.
- `--output <file>` or `-o <file>`: Output ontology file. **Required.** The format follows the extension (`.nt`, `.ttl`, `.owl`/`.xml`, `.ofn`, `.omn`, `.owx`, `.obo`; anything else is RDF/XML). A trailing `.gz` (e.g. `result.nt.gz`) gzip-compresses the output.
- `--reduce`: Run a transitive reduction pass after reasoning, removing the output's `SubClassOf`
  axioms of named classes that are redundant in the class hierarchy of the input and the output
  (i.e. already implied indirectly through another superclass, asserted or inferred). With
  `--include-indirect true`, this drops an inferred `A ⊑ C` if the input asserts `A ⊑ B` and
  `B ⊑ C`, as ROBOT's `reason`, `reduce` and `unmerge` do. Anonymous superclasses are reduced
  too, e.g. the existential restrictions `elk_emr` infers: `A ⊑ p some B` is dropped next to
  `A ⊑ p some C` with `C ⊑ B`, or next to `A ⊑ D` with `D ⊑ p some B`. As in ROBOT, an edge is
  only redundant through a superclass stated in the input or the output (`A ⊑ C` or `A ⊑ D`
  above), not through one the reasoner merely infers, so no information is lost for readers
  without a reasoner. Can be passed bare (`--reduce`, meaning
  true) or with an explicit value (`--reduce true` / `--reduce false`).
- `--reduce-reasoner <name>`: Use a different reasoner for the `--reduce` step than the one
  used for reasoning. If omitted, `--reduce` reuses whatever `--reasoner` you specified.
  Requires `--reduce`.
- `--skolemize`: Replace the blank nodes of the output with IRIs, so no information is lost for
  consumers that can't keep blank nodes. See [Replacing blank nodes](#replacing-blank-nodes).
- `--skolem-base <iri>`: Prefix of those IRIs. Default: `urn:uuid:`. Requires `--skolemize`.
- `--skolem-scope <string>`: Separates the IRIs of different outputs, e.g. the output graph IRI.
  Requires `--skolemize`.

## `explain`

Computes justifications (minimal sets of axioms responsible for an entailment) and writes them
to a Markdown file, using the OWL Explanation library. As in ROBOT, each justification is shown as a tree: an axiom
is indented under the axiom it builds on (`A SubClassOf B`, then `B SubClassOf C` one level
deeper); axioms without a single subject, such as disjointness, and all axioms of an
inconsistency are listed at the top level. Each entity is a link to its IRI, named by its
`rdfs:label` or else its IRI fragment. Labels and literals show as they are: characters that
Markdown would interpret are escaped, and line breaks become spaces, so each axiom is one line.

```
java -jar reasoner-orchestrator.jar explain --input <file> [--reasoner <name>] [-M <mode>] [--axiom <expr>] [--max <n>] --explanation <file.md>
```

### Options

- `--input <file>` or `-i <file>`: Input ontology file, in a format as for `reason`. **Required.**
- `--reasoner <name>` or `-r <name>`: Reasoner to use. Default: `hermit`. Explanation needs a
  reasoner that can decide arbitrary entailments; ELK is incomplete for this, so `hermit` (or
  `jfact`) is recommended. `structural` is rejected, since it does no real reasoning. An axiom
  type the reasoner can't check (with ELK, e.g. `SubObjectPropertyOf` or property
  characteristics) is rejected with an error instead of reporting no explanations.
- `-M <mode>` or `--mode <mode>`: What to explain. One of:
  - `entailment` (default) - why the ontology entails the axiom given via `--axiom`.
  - `inconsistency` - why the ontology is inconsistent (explains `owl:Thing SubClassOf owl:Nothing`).
  - `unsatisfiability` - why each named class is unsatisfiable (explains `C SubClassOf owl:Nothing`
    for every unsatisfiable class). On an inconsistent ontology this stops with an error pointing
    to `-M inconsistency`, since then every class is unsatisfiable.
- `--axiom <expr>` or `-a <expr>`: The axiom to explain, in **Manchester syntax** (e.g.
  `"Cat SubClassOf: Animal"`). **Required for `-M entailment`**, ignored otherwise. Entity names
  are resolved against the ontology and its imports (by `rdfs:label` or IRI fragment); full IRIs in `<...>` also work.
  A name with spaces goes in single quotes, as usual in Manchester syntax: `"'Vegetarian Pizza' SubClassOf: Pizza"`.
- `--max <n>` or `-m <n>`: Maximum number of explanations to compute per entailment. Default: `1`.
- `--catalog <file>`: `catalog-v001.xml`-style catalog file for resolving imports.
- `--local-imports-only`: As for `reason`.
- `--explanation <file.md>` or `-e <file.md>`: Output Markdown file. **Required.**
- `--output <file>` or `-o <file>`: Optional. Also save the union of justification axioms
  behind every explanation found - i.e. exactly what's summarized in the Markdown's "Axiom
  Impact" section - as a standalone ontology to this file. This is not the input ontology and
  not its imports closure; it's only the axioms the explanation(s) actually used.
- `--format <fmt>`: `nt` (default, N-Triples) | `ttl` (Turtle). Only relevant with `--output`.
- `--skolemize`, `--skolem-base <iri>`, `--skolem-scope <string>`: Replace the blank nodes in
  `--output` with IRIs, as for `reason` (see [Replacing blank nodes](#replacing-blank-nodes)).

### Explain examples

```
# Why is each class unsatisfiable?
java -jar reasoner-orchestrator.jar explain --input onto.owl --reasoner hermit \
  -M unsatisfiability --explanation unsat.md

# Why is the ontology inconsistent?
java -jar reasoner-orchestrator.jar explain --input onto.owl --reasoner hermit \
  -M inconsistency --explanation incon.md

# Why does the ontology entail a specific axiom (up to 3 justifications)?
java -jar reasoner-orchestrator.jar explain --input onto.owl --reasoner hermit \
  -M entailment --axiom "Cat SubClassOf: Animal" --max 3 --explanation ent.md

# Also save the justification axioms themselves as a small standalone ontology
java -jar reasoner-orchestrator.jar explain --input onto.owl --reasoner hermit \
  -M inconsistency --explanation incon.md --output incon.nt --format nt
```

## `validate-profile`

Validates an ontology against the OWL 2 profiles using OWLAPI's built-in profile checkers. No
physical merge is needed: the profile checkers validate the ontology's entire imports closure
directly, and the ontology is loaded with its imports already resolved (via the optional
catalog), so the in-memory ontology already *is* the closure.

Profiles are checked in the order Full, DL, EL, QL, RL. Every profile other than Full is a
sub-language of Full, so if an ontology is not even in OWL 2 Full it cannot be in any of the
others, and the remaining checks are skipped.

OWLAPI's profile checkers work on the ontology as OWLAPI's lenient parser built it: it fills in
missing declarations and accepts documents without an ontology header. So before them, every RDF
document of the imports closure read from a file is checked for what OWL 2's mapping to RDF
requires of the graph itself: exactly one ontology header (a node of type `owl:Ontology`; empty
documents are exempt), and a declaration of every class, property and datatype (named
individuals need none; the OWL 1 forms such as `owl:SymmetricProperty` count). An RDF graph
violating this is only OWL 2 Full, and the reason is logged as a warning ("Only OWL 2 Full: ...").
This reads each document once more as a stream (on 800,000 triples: 6.5 s instead of 5.3 s).

Other RDF-level constructs are not checked, e.g. statements about the OWL vocabulary itself; a
graph that is only OWL 2 Full because of them can still be reported as DL. In the W3C OWL 2
conformance tests, the check corrects 25 of the 27 such tests; the one DL test without an
ontology header (WebOnt-I5.5-005, from OWL 1) is now reported as Full only.

```
java -jar reasoner-orchestrator.jar validate-profile --input <file> [--catalog <file>] [--profile <name>]
```

### Options

- `--input <file>` or `-i <file>`: Input ontology file, in a format as for `reason`. **Required.**
- `--catalog <file>`: `catalog-v001.xml`-style catalog file for resolving imports (optional).
- `--local-imports-only`: As for `reason`.
- `--profile <name>` or `-p <name>`: A single profile to check: `Full` | `DL` | `EL` | `QL` | `RL`
  (case-insensitive; printed in this canonical spelling). If omitted, every profile is checked.

Output contract (for scripting): the names of the profiles the ontology conforms to are printed
to **stdout**, one per line, in the order Full, DL, EL, QL, RL. Nothing else goes to stdout (all
logging/diagnostics go to stderr), so a caller can read stdout directly as the list of valid
profiles. Exit code is `0` whenever validation ran, regardless of the result; a genuine failure
(bad input, unknown profile) exits non-zero with an exception.

### `validate-profile` examples

```
# Which profiles does the ontology conform to?
java -jar reasoner-orchestrator.jar validate-profile --input onto.owl

# Does it conform to OWL 2 EL specifically?
java -jar reasoner-orchestrator.jar validate-profile --input onto.owl --profile EL
```

## Replacing blank nodes

Inferred axioms with class expressions (e.g. `A SubClassOf: p some B`, which `elk_emr` adds),
inverse properties or disjointness of three or more classes are written to RDF with blank nodes.
`--skolemize` (for `reason`, and for `explain --output`) replaces each blank node with an IRI
`<skolem-base><uuid>`, keeping every triple; this needs RDF output (N-Triples, Turtle, RDF/XML).

- The UUIDs are name-based (version 5) and computed from what the blank node stands for: its
  outgoing triples (nested blank nodes included), the triples pointing to it, and the
  `--skolem-scope`. The same output therefore always gets the same IRIs, which keeps re-runs and
  diffs stable. Two blank nodes only get the same IRI if they would produce identical triples.
- Blank nodes in a reference cycle, e.g. anonymous individuals that refer to each other, have no
  such content (OWLAPI writes class expressions without cycles). Their IRIs, and those of the
  blank nodes connected to them, are random and differ between runs; a warning is logged.
- The UUID namespace is `uuid5(NAMESPACE_URL, "https://vocab.eccenca.com/reasoner/skolem")` =
  `b4971758-d8b5-5cae-b898-55e5df380a78`.
- For IRIs that consumers can recognize as replaced blank nodes, use RDF 1.1's well-known path
  under a domain you control, e.g. `--skolem-base https://example.org/.well-known/genid/`.
- With a fixed base, the same expression gets the same IRI in every output unless
  `--skolem-scope` differs, e.g. the IRI of the graph the output is loaded into.
- Only the triples involving blank nodes are kept in memory: the other triples are written at
  once, and the replaced ones at the end of the output.
- The result is lossless RDF but no longer OWL 2 in RDF: the OWL mapping requires blank nodes
  for class expressions, so tools that read the graph as an ontology may misinterpret these
  nodes. Blank nodes are therefore kept unless `--skolemize` is given.

## Available Reasoners

- `hermit`: HermiT, complete for OWL 2 DL, from a fork of HermiT 1.4.5.519 with fixes
  (`net.sourceforge.owlapi:org.semanticweb.hermit:1.4.6.519-eccenca.15`). HermiT 1.4.5.519, the latest release, gives individuals types that aren't
  entailed and misses others, with results that vary between runs, misses same individuals, and
  crashes on a union that simplifies to an empty one (e.g. in `owl:Thing SubClassOf owl:Nothing`).
  With the fixes, it gives the same answers as JFact on 3,000 random test ontologies with nominals
  and 2,000 with many property axioms, and finishes each within 20 s. It classifies ontologies
  without disjunctions (Horn ontologies) by saturation instead of one test per class, e.g. the
  GALEN medical ontology in 23 s instead of not within an hour. In the W3C OWL 2 conformance tests it gave no wrong answer; on two deliberately hard tests it did
  not finish within 10 minutes. Neither `reason` nor `explain` has a time limit, unless one is
  set with `--timeout`.
- `elk`: ELK, complete for classification and instance checking in OWL 2 EL, from a fork of ELK
  0.6.0 with fixes (`io.github.liveontologies:elk-owlapi:0.6.1-eccenca.2`). ELK 0.6.0, the latest release, misses a type of an
  individual when a class is equivalent to it (`C EquivalentTo {a}`) and fails when `owl:Thing` is
  (e.g. `owl:Thing SubClassOf {a}`); the fork also classifies ontologies with transitive properties
  and property chains faster (FMA and UBERON: 44 instead of 158 s), with the same results. It ignores axioms
  it doesn't support, and the log (stderr) lists them by kind ("Potential incompleteness due to
  occurrences of HasKey"): everything outside OWL 2 EL, and within it keys
  (`HasKey`), self restrictions, the bottom properties and clashes between datatype values. It
  only checks class-level entailments (subclasses, equivalent and disjoint classes, class and
  property assertions, same and different individuals, domains). It compares data values in
  `DataHasValue` restrictions by their lexical form only, ignoring the datatype and the language
  tag: `"Paris"@en`, `"Paris"@fr` and `"Paris"` are the same value for it, and so are
  `"3"^^xsd:integer` and `"3"^^xsd:string`, while `"3"^^xsd:integer` and `"3.0"^^xsd:decimal` are
  not. With such restrictions it can infer wrong subclass and equivalence axioms or report a
  consistent ontology as inconsistent ([ELK issue #71](https://github.com/liveontologies/elk-reasoner/issues/71));
  use `hermit` or `jfact` for them.
- `elk_emr`: ELK wrapped in an `ExpressionMaterializingReasoner` (EMR), which additionally infers
  existential restrictions (`C SubClassOf: R some D`) as superclasses. There is no separate
  `--emr` flag; requesting `elk_emr` as the reasoner is what triggers it. The EMR is adapted from
  the geneontology one that ROBOT uses, which gives the same restrictions but also returns its
  helper classes (one per property and filler) as types and superclasses, in place of some of the
  real direct ones; reasoner-orchestrator's leaves them out.
- `jfact`: JFact, from a fork of JFact 5.0.3 with fixes
  (`net.sourceforge.owlapi:jfact:5.0.4-eccenca.15`). JFact 5.0.3, the
  latest release, misses subsumptions and equivalences, infers wrong subsumptions with datatype
  restrictions, and gives results that vary between runs. With the fixes, its class hierarchy is
  the same as HermiT's on the pizza, wine, food, koala and travel ontologies, in every run. It
  still lacks reasoning that HermiT has: keys (`HasKey`), disjoint data properties and parts of
  datatype reasoning (e.g. with `owl:rational`) give no inferences or inconsistencies (12 of the
  263 OWL 2 conformance tests for JFact fail this way). It takes `rdf:XMLLiteral` values that differ
  only in formatting for different values, which can make a consistent ontology inconsistent, e.g.
  with a functional data property. On 3,000 random test ontologies with nominals and 2,000 with
  many property axioms, it gives the same answers as HermiT and finishes each within 20 s, in any
  order of the axioms. Prefer `hermit` unless JFact is needed; on large datasets of individuals
  linked by properties, `jfact` is a little faster (see below).
- `structural`: OWLAPI's built-in structural reasoner (lightweight, no real inference)

### Large ontologies and datasets

Everything is held in memory: OWLAPI loads the whole imports closure, and the reasoners work in
memory. Measured with 200,000 individuals of the lowest class of a chain of 10 classes (48 MB of
N-Triples, 1.8 million inferred class assertions, `--include-indirect` and `--reduce`):

| Reasoner | Time | Peak heap |
|---|---|---|
| `elk` | 22 s | 1.8 GB |
| `hermit` | 30 s | 2.4 GB |
| `jfact` | 25 s | 2.7 GB |

- How `hermit` and `jfact` scale depends on the ontology. With individuals that only have types,
  spread over the 512 lowest classes of a tree of 1,023 classes, both grow linearly and take about
  the same time (5,000 individuals: 2 s, 40,000: 6 s). When the individuals are linked by
  properties in an ontology with existential restrictions, both still grow about linearly,
  `jfact` a little faster: with the pizza ontology and pizzas linked to their toppings, `reason`
  with class assertions takes 0.8 s for 100 pizzas with `hermit`, 1.6 s for 800, 4.4 s for 4,000
  and 19 s for 20,000; `jfact` takes 1.5 s for 800, 4 s for 4,000 and 15 s for 20,000, where `elk`
  takes 9 s; all three give the same output. Use `elk` for large instance data if the ontology is
  within OWL 2 EL, otherwise `hermit` or `jfact`.
- `elk_emr` creates a helper class for every class and every object property used in class or
  property axioms, so its memory grows with classes × properties: about 0.7 GB for 5,000 classes
  and 40 properties, where `elk` needs 30 MB.
- The heap is set with `-Xmx` or `-XX:MaxRAMPercentage` on the `java` command line.

## Example Usage

```
java -jar reasoner-orchestrator.jar reason --input ontology.owl --reasoner elk \
  --axiom-generators "subclass disjointclasses" --output reasoned.owl

java -jar reasoner-orchestrator.jar reason --input ontology.owl --reasoner elk_emr \
  --output reasoned-emr.owl

java -jar reasoner-orchestrator.jar reason --input ontology.owl --reasoner hermit \
  --output reduced.owl --reduce
```

## Building

The three reasoners are forks with fixes, which their own repositories publish to the GitHub
package registry of eccenca. That registry serves nothing anonymously, so a build needs a GitHub
token with the `read:packages` scope, whoever runs it:

- Locally, put the three servers of `ci-settings.xml` into `~/.m2/settings.xml`, with your GitHub
  user name and a [personal access token](https://github.com/settings/tokens) that has
  `read:packages`. The server ids have to be those of the `<repositories>` in `pom.xml`:
  `github-elk-reasoner`, `github-hermit-reasoner` and `github-jfact`.
- The workflows pass `ci-settings.xml` to Maven (`MAVEN_ARGS` in `.github/workflows/`) and fill
  `GITHUB_PACKAGES_USER` and `GITHUB_PACKAGES_TOKEN` from `github.actor` and the run's
  `GITHUB_TOKEN`, which may read the packages of the organisation. Nothing to configure.

Maven 3.10 and later warn once per server that it is "using credentials of server
'github-...' ... although no repository or mirror with this id is declared in settings": the
repositories are declared in `pom.xml`, not in the settings file. Adding
`<repositoryOrigins>https://maven.pkg.github.com</repositoryOrigins>` to each server silences it,
but only for Maven 3.10 and later; `ci-settings.xml` leaves it out because it has to work with
the Maven of the runner image as well, which is older. The warning is harmless: the credentials
are used for the repositories that `pom.xml` declares.

The sources of the forks are at <https://github.com/eccenca/jfact>,
<https://github.com/eccenca/hermit-reasoner> and <https://github.com/eccenca/elk-reasoner>; each
release there has the jars attached and a changelog of its fixes.

## Versioning

The version is computed from git at build time by the
[maven-git-versioning-extension](https://github.com/qoomon/maven-git-versioning-extension)
(configured in `.mvn/`); the `0.0.0` in `pom.xml` is only a placeholder. Release tags have the
form `v0.0.1`:

| Built from | Version |
|---|---|
| tag `v0.0.1` | `0.0.1` |
| branch `develop`, after tag `v0.0.1` | `0.0.2-develop-SNAPSHOT` |
| detached commit `abc1234`, after tag `v0.0.1` | `0.0.2-abc1234-SNAPSHOT` |
| any branch, no tag yet | `0.0.1-<branch>-SNAPSHOT` |

`java -jar reasoner-orchestrator.jar --version` prints the version and the commit the jar was built
from, e.g. `reasoner-orchestrator 0.0.1 (commit 7907505…)`. To see the version Maven computes:
`mvn help:evaluate -Dexpression=project.version -q -DforceStdout`.

The workflows check out the full history (`fetch-depth: 0`), which the extension needs to find
the last tag; it reads the branch or tag being built from the environment, since the checkout is
a detached HEAD. In IntelliJ, the extension can be disabled for the Maven import with
`-Dversioning.disable=true`.

Eclipse-based IDEs, including VS Code's Java extension, build into `target-ide/` instead of
`target/` (profile `ide` in `pom.xml`): their compiler also writes classes for code that doesn't
compile, which Maven would take as up to date.

## Software bill of materials

`mvn package` also writes a [CycloneDX](https://cyclonedx.org/) SBOM of the libraries bundled in
the jar to `target/reasoner-orchestrator.cdx.json`. The jar is shaded: it keeps only the Maven metadata
(`META-INF/maven/…/pom.properties`) the libraries were published with, so a vulnerability scan of
the jar misses libraries published without it (e.g. trove4j, xz, caffeine). The SBOM
lists all of them with their exact versions. `task check:trivy` scans both the jar and the SBOM:

```shell
trivy rootfs --scanners vuln target/reasoner-orchestrator.jar
trivy sbom target/reasoner-orchestrator.cdx.json
```

Wherever the jar is shipped (e.g. in the cmem plugin), ship the SBOM from the same build with it
and replace both together.

The SBOM lacks the licenses of a few libraries, whose poms don't name one or which CycloneDX can't
read; `META-INF/THIRD-PARTY.txt` in the jar has them all.

This is the only vulnerability scan of the reasoners, and it is meant to be: the repositories of
the forks ([JFact](https://github.com/eccenca/jfact),
[HermiT](https://github.com/eccenca/hermit-reasoner),
[ELK](https://github.com/eccenca/elk-reasoner)) deliberately have none. What they declare in their
poms is not what is shipped, because `dependencyManagement` here replaces it: their trees carry
Jackson 2.16.1 and 2.13.5 and Guava 33.0.0-jre, with several vulnerabilities rated high, while the
jar bundles Jackson 2.23.0 and Guava 33.8.0-jre. A scan of a fork would report those versions,
which never reach a container, and the findings would have to be suppressed one by one. The scan
here covers the forks themselves, their own libraries (trove4j, automaton, commons-cli, which no
other project brings) and everything else in the jar, at the versions that are actually shipped.

The gap this leaves: a project that resolves a fork straight from the GitHub package registry and
manages no dependency versions of its own gets the vulnerable defaults, unwarned. The fix for that
would be to pin the versions in the forks, not to scan them.

## Licenses of the bundled libraries

The jar bundles libraries under the Apache License, the LGPL (HermiT, JFact, owlexplanation and
others), the EPL and BSD-style licenses. Their licenses require them to be passed on with the
libraries, so the jar contains:

- `META-INF/THIRD-PARTY.txt`: every bundled library with its version and license, from its pom or
  from `src/license/override-THIRD-PARTY.properties`. A library that has neither fails the build.
- `META-INF/licenses/`: the license texts, and a README that says which library each applies to
  and where the source code of the libraries is: for the reasoner forks, a link to the GitHub
  release of each version in the jar. Maven fills in their versions from the `*.version`
  properties of the pom, so the links follow an update of a fork.
- `META-INF/third-party/<library>/`: the license and notice files of the library's own jar, with
  its copyright lines. Shading used to overwrite these with each other.

When a dependency is added or updated, check `META-INF/licenses/README.txt` for a license that
isn't covered yet.
