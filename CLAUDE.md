# Working in this project

`README.md` describes what this program does and how to build it; this file is what an agent
needs on top of it.

## Five repositories, one chain

A change here reaches a customer through four other repositories:

| Repository | Role |
|---|---|
| [jfact](https://github.com/eccenca/jfact), [hermit-reasoner](https://github.com/eccenca/hermit-reasoner), [elk-reasoner](https://github.com/eccenca/elk-reasoner) | forks of the reasoners, with fixes; each publishes to the GitHub package registry of eccenca |
| **reasoner-orchestrator** (here) | the command line program that drives them, shaded into one jar and released with its SBOM |
| [cmem-plugin-reason](https://github.com/eccenca/cmem-plugin-reason) | the Corporate Memory plugin, which fetches that jar from a release and bundles it |

The eccenca-dataintegration-plugins-docker image installs the plugin, so the jar built here runs
in a customer's container.

Versions are pinned at each step: the forks by `<elk.version>`, `<hermit.version>` and
`<jfact.version>` in `pom.xml` here, this program by `REASONER_VERSION` and two checksums in the
Taskfile of the plugin. Bumping a reasoner therefore means a release here and a bump there.

## Releasing

- `develop` is the default branch, tags are `v<version>`, and the version comes from the tag
  through the git versioning extension, not from `pom.xml` (see "Versioning" in `README.md`).
- A release is a `Release <version>` commit that renames `## [Unreleased]` in `CHANGELOG.md` to
  `## [<version>] <date>`, then the tag on that commit, then a commit that adds `[Unreleased]`
  again. `release.yml` refuses a tag whose version has no section, because that section becomes
  the notes of the release.
- `release.yml` reuses the build of the tagged commit when it is green and runs `task check`
  itself otherwise. Pushing the `Release` commit to `develop`, waiting for its build, and
  tagging that commit is therefore the fast path.
- The entries of released versions are history: they keep the names and versions they had, even
  when something is renamed afterwards.

## Things that are not obvious

- The GitHub package registry serves nothing anonymously, not even packages of a public
  repository: resolving the forks needs a token with `read:packages`. The workflows use the
  `GITHUB_TOKEN` of the run, which may read the packages of the organisation, and
  `ci-settings.xml` binds it to the three repository URLs. A local build needs a token of your
  own in `~/.m2/settings.xml`.
- The shade plugin relocates nothing, and must not: the LGPL of HermiT and JFact gives the user
  the right to replace a library, which works only while the classes keep their original names.
- `META-INF/licenses/README.txt` is filtered by Maven, so the fork versions and the links to
  their releases follow the `*.version` properties. It is the source offer the LGPL requires;
  the links have to keep working for as long as the jar is in the field.
- The reasoner forks have no vulnerability scan of their own, on purpose. `README.md` says why
  under "Software bill of materials".
