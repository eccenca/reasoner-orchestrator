The licenses of the libraries in this jar.

META-INF/THIRD-PARTY.txt lists every library with its version and license.
META-INF/third-party/<library>/ has the license and notice files that the library's own jar
contains, with its copyright lines.

This directory has the texts of the licenses:

  Apache-2.0.txt    Apache License 2.0
  BSD-3-Clause.txt  BSD 3-Clause License (owlapi-oboformat)
  EPL-2.0.txt       Eclipse Public License 2.0
  GPL-3.0.txt       GNU General Public License 3.0, which the LGPL 3.0 adds permissions to
  LGPL-2.1.txt      GNU Lesser General Public License 2.1 (JFact: version 2.1 or later; trove4j)
  LGPL-3.0.txt      GNU Lesser General Public License 3.0 (HermiT, owlexplanation, telemetry;
                    OWLAPI is under it or, at your choice, the Apache License 2.0)
  automaton.txt     dk.brics.automaton (BSD)
  rdf4j.txt         RDF4J (Eclipse Distribution License 1.0, a BSD 3-Clause License)

The libraries under the LGPL are unmodified, except JFact 5.0.4-eccenca.15, which is JFact 5.0.3
with changes by eccenca GmbH: fixes of wrong and missing inferences, of crashes and of its running
time with many individuals; and HermiT 1.4.6.519-eccenca.15, which is HermiT 1.4.5.519 with changes
by eccenca GmbH: fixes of wrong and missing types and same individuals, of a crash, and of its
running time with many individuals and with large ontologies. ELK 0.6.1-eccenca.2 (the elk-*
libraries, under the Apache License 2.0) is ELK 0.6.0 with changes by eccenca GmbH: fixes of
missing types and a crash with individuals in class expressions and of missing sub- and
superclasses of class expressions, and faster classification with transitive properties and
property chains. The source code of the unmodified ones is on Maven Central
(https://repo.maven.apache.org/maven2/), as the -sources.jar of the group, artifact and version
that THIRD-PARTY.txt gives for them. The classes of the libraries
are in this jar under their original names, so a modified version of a library can replace them
on the class path.
