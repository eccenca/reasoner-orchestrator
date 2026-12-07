# lib

A Maven repository (standard layout) for libraries that are not on Maven Central. The pom
declares it as the repository `eccenca-reasoner-lib`.

## JFact 5.0.4-eccenca.14

`net/sourceforge/owlapi/jfact/5.0.4-eccenca.14/` holds a fork of
[JFact](https://github.com/owlcs/jfact) 5.0.3 with fixes for wrong and missing inferences, false
inconsistencies, run-to-run differences in results and running time, a running time quadratic in
the number of individuals, and crashes. JFact has had no release since 5.0.3 in
2017; the fixes are meant to be proposed upstream, and once a release has them, this fork can go.

- Built from the fork's tag `jfact-5.0.4-eccenca.14` (commit a148f62, branch `develop`), which is
  owlcs/jfact `version5` at a800202 plus the fixes, each in a commit of its own, and fixes to the
  build. The fork's `CHANGELOG.md` lists the fixes and the upstream issues.
- The pom is the fork's own, so Maven resolves JFact's dependencies from it, and the SBOM lists
  them, as for any other dependency.
- The sources jar is the source code of this build. JFact is licensed under the LGPL 2.1, which
  requires the source of a modified version to be available to those who receive it.

## HermiT 1.4.6.519-eccenca.14

`net/sourceforge/owlapi/org.semanticweb.hermit/1.4.6.519-eccenca.14/` holds a fork of
[HermiT](https://github.com/owlcs/hermit-reasoner) 1.4.5.519 with fixes for wrong and missing types
and same individuals, results and running times that varied between runs, a crash on unions that
simplify to an empty one, missed inferences through property chains and property values, and its
running time with many individuals, also when they are linked by properties, with many classes, with
large `DisjointClasses` and `DifferentIndividuals` axioms, with number restrictions on
individuals, and with large ontologies (Horn ontologies are classified by saturation).
Its upstream `master` has a fix of the crash, but no release since 1.4.5.519; the fixes are meant to
be proposed upstream, and once a release has them, this fork can go.

- Built from the fork's tag `hermit-1.4.6.519-eccenca.14` (commit 7ea8335c, branch `develop`), which
  is owlcs/hermit-reasoner `master` at df7e00b9 plus the fixes, each in a commit of its own, and a
  fix to the test setup. The fork's `CHANGELOG.md` lists the fixes.
- The pom is the fork's own. Unlike 1.4.5.519, it depends on `commons-cli` instead of
  `java-getopt`, as upstream `master` does, and no longer on Axiom (with woodstox-core-asl, jaxen
  and others): it canonicalizes XML literals with the JDK.
- The sources jar is the source code of this build. HermiT is licensed under the LGPL 3.0, which
  requires the source of a modified version to be available to those who receive it.

To replace it, follow [Replacing a fork](#replacing-a-fork), with `org.semanticweb.hermit-<version>`
as the file names and `hermit.version` in the pom.

## ELK 0.6.1-eccenca.1

`io/github/liveontologies/elk-owlapi-library/0.6.1-eccenca.1/` holds a fork of
[ELK](https://github.com/liveontologies/elk-reasoner) 0.6.0 with fixes for missing types and a crash
with individuals in class expressions (a class equivalent to an individual) and missing sub- and
superclasses of class expressions, faster classification with transitive properties and property
chains (e.g. FMA and UBERON: 44 instead of 158 seconds), and updated libraries (OWLAPI 5.5.1). Its
fixes are meant to be proposed upstream, and once a release has them, this fork can go.

- Built from the fork's tag `elk-0.6.1-eccenca.1` (commit 06c8719f7, branch `develop`), which is
  liveontologies/elk-reasoner `main` at cc5567878 plus the fixes, each in a commit of its own. The
  fork's `CHANGELOG.md` lists the changes.
- On Maven Central, ELK is published as separate modules (`elk-owlapi`, `elk-reasoner`, the
  `elk-util-*` modules and others, with parent poms). This is instead ELK's OWL API library, which
  its build makes for use without Maven (`elk-distribution-owlapi`): the classes of all ELK modules
  in one jar. The pom is ours: it declares the dependencies of the ELK modules (`puli`,
  `owlapi-proof`, Guava, SLF4J), and OWLAPI as provided, so the project's own OWLAPI is used.
- ELK is licensed under the Apache License 2.0; the sources jar is the source code of this build.

To replace it, build the fork (`mvn install`), take `elk-owlapi-library-<version>.jar` and its
sources jar from `elk-distribution-parent/elk-distribution-owlapi/target/`, deploy them as in
[Replacing a fork](#replacing-a-fork) with the pom of the current version (with its version
changed, and its dependencies, if the fork's changed), and set `elk.version` in the pom.

## Replacing a fork

To replace a fork with a new build of it (`mvn package` in the fork gives the jar and the sources
jar), deploy the jar with the fork's pom, e.g. for JFact:

```
mvn deploy:deploy-file -Dfile=jfact-<version>.jar -DpomFile=pom.xml -Dpackaging=jar \
  -Dsources=jfact-<version>-sources.jar -Durl=file://$PWD/lib -DrepositoryId=lib
```

`-Dpackaging=jar` is needed because the pom's packaging is `bundle`, which would otherwise become
the file extension. Then set `jfact.version` in the pom and remove the old version's directory.

Give every new build a new version, e.g. `5.0.4-eccenca.10`, `1.4.6.519-eccenca.10` or `0.6.1-eccenca.2`. Maven copies
a release version into the local repository (`~/.m2`) once and then never reads it from `lib/`
again, and the GitLab CI caches that repository as long as the pom doesn't change: a new jar under
the same version would not be used.
