package com.eccenca.reasoner.orchestrator;

import org.semanticweb.owlapi.reasoner.OWLReasonerFactory;

import java.util.Locale;

/**
 * Single source of truth for turning a --reasoner name into an OWLReasonerFactory.
 *
 * Supported values (case-insensitive): hermit, elk, elk_emr, jfact, structural.
 *
 * "elk_emr" is ELK wrapped in the geneontology ExpressionMaterializingReasoner, which is
 * what gives you EMR (entailment minimization) behaviour equivalent to ROBOT's --emr option.
 * There is deliberately no separate --emr flag: you get EMR by asking for the elk_emr reasoner.
 */
public final class ReasonerFactoryHelper {

  private ReasonerFactoryHelper() {}

  public static OWLReasonerFactory getReasonerFactory(String reasonerName) {
    if (reasonerName == null) {
      throw new IllegalArgumentException("Reasoner name is required");
    }

    switch (reasonerName.toLowerCase(Locale.ROOT)) {
      case "elk_emr":
        // ELK with entailment minimization via expression materialization
        org.semanticweb.elk.owlapi.ElkReasonerFactory inner =
            new org.semanticweb.elk.owlapi.ElkReasonerFactory();
        return new com.eccenca.reasoner.orchestrator.emr.ExpressionMaterializingReasonerFactory(inner);
      case "elk":
        return new org.semanticweb.elk.owlapi.ElkReasonerFactory();
      case "hermit":
        return new org.semanticweb.HermiT.ReasonerFactory();
      case "jfact":
        return new uk.ac.manchester.cs.jfact.JFactFactory();
      case "structural":
        return new org.semanticweb.owlapi.reasoner.structural.StructuralReasonerFactory();
      default:
        throw new IllegalArgumentException("Unknown reasoner: " + reasonerName
            + " (expected one of: hermit, elk, elk_emr, jfact, structural)");
    }
  }

  /**
   * True if this reasoner factory produces an ExpressionMaterializingReasoner (elk_emr).
   * Useful for callers that want to log/branch on EMR mode without re-parsing the name.
   */
  public static boolean isEmr(String reasonerName) {
    return "elk_emr".equalsIgnoreCase(reasonerName);
  }
}
