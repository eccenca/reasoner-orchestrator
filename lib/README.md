# lib

A Maven repository (standard layout) for libraries that are not on Maven Central. The pom
declares it as the repository `eccenca-reasoner-lib`.

## JFact 5.0.4-eccenca.12

`net/sourceforge/owlapi/jfact/5.0.4-eccenca.12/` holds a fork of
[JFact](https://github.com/owlcs/jfact) 5.0.3 with fixes for wrong and missing inferences, false
inconsistencies, run-to-run differences in results and running time, a running time quadratic in
the number of individuals, and crashes. JFact has had no release since 5.0.3 in
2017; the fixes are meant to be proposed upstream, and once a release has them, this fork can go.

- Built from the fork's tag `jfact-5.0.4-eccenca.12` (commit 25d0b58, branch `develop`), which is
  owlcs/jfact `version5` at a800202 plus the fixes, each in a commit of its own, and fixes to the
  build. The fork's `CHANGELOG.md` lists the fixes and the upstream issues.
- The pom is the fork's own, so Maven resolves JFact's dependencies from it, and the SBOM lists
  them, as for any other dependency.
- The sources jar is the source code of this build. JFact is licensed under the LGPL 2.1, which
  requires the source of a modified version to be available to those who receive it.

## HermiT 1.4.6.519-eccenca.13

`net/sourceforge/owlapi/org.semanticweb.hermit/1.4.6.519-eccenca.13/` holds a fork of
[HermiT](https://github.com/owlcs/hermit-reasoner) 1.4.5.519 with fixes for wrong and missing types
and same individuals, results and running times that varied between runs, a crash on unions that
simplify to an empty one, missed inferences through property chains and property values, and its
running time with many individuals, also when they are linked by properties, with many classes, with
large `DisjointClasses` and `DifferentIndividuals` axioms, and with number restrictions on
individuals.
Its upstream `master` has a fix of the crash, but no release since 1.4.5.519; the fixes are meant to
be proposed upstream, and once a release has them, this fork can go.

- Built from the fork's tag `hermit-1.4.6.519-eccenca.13` (commit 39752149, branch `develop`), which
  is owlcs/hermit-reasoner `master` at df7e00b9 plus the fixes, each in a commit of its own, and a
  fix to the test setup. The fork's `CHANGELOG.md` lists the fixes.
- The pom is the fork's own. Unlike 1.4.5.519, it depends on `commons-cli` instead of
  `java-getopt`, as upstream `master` does, and no longer on Axiom (with woodstox-core-asl, jaxen
  and others): it canonicalizes XML literals with the JDK.
- The sources jar is the source code of this build. HermiT is licensed under the LGPL 3.0, which
  requires the source of a modified version to be available to those who receive it.

To replace it, follow [Replacing a fork](#replacing-a-fork), with `org.semanticweb.hermit-<version>`
as the file names and `hermit.version` in the pom.

## Replacing a fork

To replace a fork with a new build of it (`mvn package` in the fork gives the jar and the sources
jar), deploy the jar with the fork's pom, e.g. for JFact:

```
mvn deploy:deploy-file -Dfile=jfact-<version>.jar -DpomFile=pom.xml -Dpackaging=jar \
  -Dsources=jfact-<version>-sources.jar -Durl=file://$PWD/lib -DrepositoryId=lib
```

`-Dpackaging=jar` is needed because the pom's packaging is `bundle`, which would otherwise become
the file extension. Then set `jfact.version` in the pom and remove the old version's directory.

Give every new build a new version, e.g. `5.0.4-eccenca.10` or `1.4.6.519-eccenca.10`. Maven copies
a release version into the local repository (`~/.m2`) once and then never reads it from `lib/`
again, and the GitLab CI caches that repository as long as the pom doesn't change: a new jar under
the same version would not be used.
