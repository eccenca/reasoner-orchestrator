package com.eccenca.reasoner.orchestrator;

import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.profiles.OWLProfileReport;
import org.semanticweb.owlapi.profiles.Profiles;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * OWL 2 profile validation, replacing ROBOT's "merge ... validate-profile" pipeline.
 *
 * No physical "merge" is needed: OWLAPI's profile checkers ({@link Profiles#checkOntology})
 * validate the ontology's entire <em>imports closure</em>, and the ontology is loaded with its
 * imports already resolved (via the optional catalog), so the in-memory ontology already is the
 * closure. Validating it therefore matches what ROBOT produced by merging first.
 *
 * Profiles are checked in the order Full, DL, EL, QL, RL. Every profile other than Full is a
 * sub-language of Full, so if an ontology is not even in OWL 2 Full it cannot be in any of the
 * others.
 *
 * OWLAPI's checkers work on the ontology as OWLAPI's lenient parser built it. The conditions
 * OWL 2 puts on the RDF graph itself (an ontology header, declarations) are checked first by
 * {@link RdfSpeciesCheck}: an RDF graph violating them is only OWL 2 Full.
 */
public final class ValidateProfileOperation {

  private static final Logger logger = LoggerFactory.getLogger(ValidateProfileOperation.class);

  /** Profile names (as used by callers / ROBOT) mapped to the OWLAPI profile, in report order. */
  private static final Map<String, Profiles> PROFILES = new LinkedHashMap<>();

  static {
    PROFILES.put("Full", Profiles.OWL2_FULL);
    PROFILES.put("DL", Profiles.OWL2_DL);
    PROFILES.put("EL", Profiles.OWL2_EL);
    PROFILES.put("QL", Profiles.OWL2_QL);
    PROFILES.put("RL", Profiles.OWL2_RL);
  }

  private ValidateProfileOperation() {}

  /**
   * Check a single named profile.
   *
   * @param profileName one of Full, DL, EL, QL, RL (case-insensitive)
   * @return the profile report (use {@link OWLProfileReport#isInProfile()})
   */
  public static OWLProfileReport check(OWLOntology ontology, String profileName) {
    Profiles profile = resolve(profileName);
    return profile.checkOntology(ontology);
  }

  /**
   * Check every profile and return the names (Full, DL, EL, QL, RL) the ontology conforms to,
   * in report order. If the ontology is not in OWL 2 Full, the result is empty.
   */
  public static List<String> validProfiles(OWLOntology ontology) {
    List<String> valid = new ArrayList<>();
    boolean onlyFull = !rdfConditionsHold(ontology);
    for (Map.Entry<String, Profiles> entry : PROFILES.entrySet()) {
      if (onlyFull && !"Full".equals(entry.getKey())) {
        break;
      }
      OWLProfileReport report = entry.getValue().checkOntology(ontology);
      if (report.isInProfile()) {
        valid.add(entry.getKey());
      } else if ("Full".equals(entry.getKey())) {
        // Not even OWL 2 Full: it cannot be in any sub-profile, so stop early.
        logger.info("Ontology is not in OWL 2 Full; skipping the remaining sub-profiles.");
        break;
      }
    }
    return valid;
  }

  /**
   * Whether the ontology is in the named profile: as {@link #check}, and for any profile but Full
   * also the conditions OWL 2 puts on the RDF graph (see {@link RdfSpeciesCheck}).
   */
  public static boolean inProfile(OWLOntology ontology, String profileName) {
    String name = canonicalName(profileName);
    if (!"Full".equals(name) && !rdfConditionsHold(ontology)) {
      return false;
    }
    return check(ontology, name).isInProfile();
  }

  /** Whether the RDF graph meets OWL 2 DL's conditions; logs what it violates. */
  private static boolean rdfConditionsHold(OWLOntology ontology) {
    List<String> violations = RdfSpeciesCheck.violations(ontology);
    int shown = Math.min(violations.size(), 10);
    for (String violation : violations.subList(0, shown)) {
      logger.warn("Only OWL 2 Full: {}", violation);
    }
    if (violations.size() > shown) {
      logger.warn("Only OWL 2 Full: ... {} more violations", violations.size() - shown);
    }
    return violations.isEmpty();
  }

  /**
   * The canonical spelling (Full, DL, EL, QL, RL) of a case-insensitive profile name.
   *
   * @throws IllegalArgumentException for an unknown profile name
   */
  public static String canonicalName(String profileName) {
    if (profileName == null) {
      throw new IllegalArgumentException("Profile name is required");
    }
    for (String name : PROFILES.keySet()) {
      if (name.equalsIgnoreCase(profileName.trim())) {
        return name;
      }
    }
    throw new IllegalArgumentException("Unknown profile: " + profileName
        + " (expected one of: Full, DL, EL, QL, RL)");
  }

  private static Profiles resolve(String profileName) {
    return PROFILES.get(canonicalName(profileName));
  }
}
