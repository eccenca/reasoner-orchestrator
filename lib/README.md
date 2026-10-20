# lib

A Maven repository (standard layout) for libraries that are not on Maven Central. The pom
declares it as the repository `eccenca-reasoner-lib`.

## JFact 5.0.4-eccenca.5

`net/sourceforge/owlapi/jfact/5.0.4-eccenca.5/` holds a fork of
[JFact](https://github.com/owlcs/jfact) 5.0.3 with fixes for wrong and missing inferences, false
inconsistencies, run-to-run differences in results and running time, a running time quadratic in
the number of individuals, and crashes. JFact has had no release since 5.0.3 in
2017; the fixes are meant to be proposed upstream, and once a release has them, this fork can go.

- Built from the fork's tag `jfact-5.0.4-eccenca.5` (commit 06ec389, branch `fixes`), which is
  owlcs/jfact `version5` at a800202 plus the fixes, each in a commit of its own, and fixes to the
  build. The fork's `CHANGELOG.md` lists the fixes and the upstream issues.
- The pom is the fork's own, so Maven resolves JFact's dependencies from it, and the SBOM lists
  them, as for any other dependency.
- The sources jar is the source code of this build. JFact is licensed under the LGPL 2.1, which
  requires the source of a modified version to be available to those who receive it.

To replace it with a new build of the fork (`mvn package` in the fork gives the jar and the sources
jar), deploy the jar with the fork's pom:

```
mvn deploy:deploy-file -Dfile=jfact-<version>.jar -DpomFile=pom.xml -Dpackaging=jar \
  -Dsources=jfact-<version>-sources.jar -Durl=file://$PWD/lib -DrepositoryId=lib
```

`-Dpackaging=jar` is needed because the pom's packaging is `bundle`, which would otherwise become
the file extension. Then set `jfact.version` in the pom and remove the old version's directory.

Give every new build a new version, e.g. `5.0.4-eccenca.6`. Maven copies a release version into
the local repository (`~/.m2`) once and then never reads it from `lib/` again, and the GitLab CI
caches that repository as long as the pom doesn't change: a new jar under the same version would
not be used.
