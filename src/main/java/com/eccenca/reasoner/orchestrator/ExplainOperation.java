package com.eccenca.reasoner.orchestrator;

import org.semanticweb.owl.explanation.api.Explanation;
import org.semanticweb.owl.explanation.api.ExplanationGenerator;
import org.semanticweb.owl.explanation.api.ExplanationGeneratorFactory;
import org.semanticweb.owl.explanation.impl.blackbox.Configuration;
import org.semanticweb.owl.explanation.impl.blackbox.ContractionStrategy;
import org.semanticweb.owl.explanation.impl.blackbox.DivideAndConquerContractionStrategy;
import org.semanticweb.owl.explanation.impl.blackbox.EntailmentCheckerFactory;
import org.semanticweb.owl.explanation.impl.blackbox.ExpansionStrategy;
import org.semanticweb.owl.explanation.impl.blackbox.InitialEntailmentCheckStrategy;
import org.semanticweb.owl.explanation.impl.blackbox.StructuralTypePriorityExpansionStrategy;
import org.semanticweb.owl.explanation.impl.blackbox.checker.BlackBoxExplanationGeneratorFactory;
import org.semanticweb.owl.explanation.impl.blackbox.checker.InconsistentOntologyExplanationGeneratorFactory;
import org.semanticweb.owl.explanation.impl.blackbox.checker.SatisfiabilityEntailmentCheckerFactory;
import org.semanticweb.owlapi.apibinding.OWLManager;
import org.semanticweb.owlapi.manchestersyntax.renderer.ManchesterOWLSyntaxOWLObjectRendererImpl;
import org.semanticweb.owlapi.util.mansyntax.ManchesterOWLSyntaxParser;
import org.semanticweb.owlapi.expression.OWLEntityChecker;
import org.semanticweb.owlapi.expression.ShortFormEntityChecker;
import org.semanticweb.owlapi.model.*;
import org.semanticweb.owlapi.model.parameters.AxiomAnnotations;
import org.semanticweb.owlapi.model.parameters.Imports;
import org.semanticweb.owlapi.reasoner.Node;
import org.semanticweb.owlapi.reasoner.OWLReasoner;
import org.semanticweb.owlapi.reasoner.OWLReasonerFactory;
import org.semanticweb.owlapi.reasoner.structural.StructuralReasonerFactory;
import org.semanticweb.owlapi.util.AnnotationValueShortFormProvider;
import org.semanticweb.owlapi.util.BidirectionalShortFormProviderAdapter;
import org.semanticweb.owlapi.util.ShortFormProvider;
import org.semanticweb.owlapi.util.SimpleShortFormProvider;
import org.slf4j.Logger;
import uk.ac.manchester.cs.owlapi.modularity.ModuleType;
import uk.ac.manchester.cs.owlapi.modularity.SyntacticLocalityModuleExtractor;
import org.slf4j.LoggerFactory;

import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Compute explanations (justifications) for entailments, using the OWL Explanation library -
 * the same library ROBOT's "explain" command is built on. This is a stripped-down version that
 * covers the three modes we care about:
 *
 * <ul>
 *   <li><b>entailment</b> - why does the ontology entail a given axiom (Manchester syntax)?</li>
 *   <li><b>inconsistency</b> - why is the ontology inconsistent? (explains owl:Thing ⊑ owl:Nothing)</li>
 *   <li><b>unsatisfiability</b> - why is each named class unsatisfiable? (explains C ⊑ owl:Nothing)</li>
 * </ul>
 *
 * The result is rendered to Markdown, matching the spirit of ROBOT's "--explanation out.md".
 */
public final class ExplainOperation {

  private static final Logger logger = LoggerFactory.getLogger(ExplainOperation.class);

  /** Supported values for the "-M / --mode" option. */
  public enum Mode {
    ENTAILMENT,
    INCONSISTENCY,
    UNSATISFIABILITY;

    static Mode parse(String value) {
      if (value == null) {
        return ENTAILMENT;
      }
      switch (value.trim().toLowerCase(Locale.ROOT)) {
        case "entailment":
          return ENTAILMENT;
        case "inconsistency":
          return INCONSISTENCY;
        case "unsatisfiability":
          return UNSATISFIABILITY;
        default:
          throw new IllegalArgumentException("Unknown explanation mode: " + value
              + " (expected one of: entailment, inconsistency, unsatisfiability)");
      }
    }
  }

  private ExplainOperation() {}

  /**
   * The outcome of an explain run: the rendered Markdown, plus the union of every axiom that
   * appeared in any explanation's justification (i.e. exactly what the Markdown's "Axiom
   * Impact" section lists). Callers that want a graph representation of "what was explained" -
   * as opposed to a dump of the whole input ontology - should use {@link #axioms}, not go back
   * to the loaded {@code OWLOntology}.
   */
  public static final class Result {
    public final String markdown;
    public final Set<OWLAxiom> axioms;

    private Result(String markdown, Set<OWLAxiom> axioms) {
      this.markdown = markdown;
      this.axioms = axioms;
    }
  }

  /**
   * Run the requested explanation mode against the ontology and render the result as Markdown.
   * Thin wrapper over {@link #explain} for callers that only need the Markdown.
   *
   * @param ontology the ontology to explain over
   * @param reasonerFactory the reasoner factory driving the (black-box) explanation generator
   * @param mode which kind of explanation to compute
   * @param axiomExpression Manchester-syntax axiom to explain; required for ENTAILMENT, ignored otherwise
   * @param maxExplanations maximum number of explanations to compute per entailment (>= 1)
   * @return a Markdown document describing the explanations found
   */
  public static String explainAsMarkdown(OWLOntology ontology, OWLReasonerFactory reasonerFactory,
      Mode mode, String axiomExpression, int maxExplanations) {
    return explain(ontology, reasonerFactory, mode, axiomExpression, maxExplanations).markdown;
  }

  /**
   * Run the requested explanation mode against the ontology, returning both the rendered
   * Markdown and the union of justification axioms across every explanation found.
   *
   * @param ontology the ontology to explain over
   * @param reasonerFactory the reasoner factory driving the (black-box) explanation generator
   * @param mode which kind of explanation to compute
   * @param axiomExpression Manchester-syntax axiom to explain; required for ENTAILMENT, ignored otherwise
   * @param maxExplanations maximum number of explanations to compute per entailment (>= 1)
   * @return the Markdown document and the axioms it was built from
   */
  public static Result explain(OWLOntology ontology, OWLReasonerFactory reasonerFactory,
      Mode mode, String axiomExpression, int maxExplanations) {
    checkReasoner(reasonerFactory);

    OWLDataFactory df = ontology.getOWLOntologyManager().getOWLDataFactory();
    ShortFormProvider sfp = createShortFormProvider(ontology);

    // Two renderers: one produces plain Manchester text (used for sorting), the other renders
    // every entity as a Markdown link "[label](IRI)" via the token-substitution provider below.
    ManchesterOWLSyntaxOWLObjectRendererImpl plain = new ManchesterOWLSyntaxOWLObjectRendererImpl();
    plain.setShortFormProvider(sfp);
    LinkingShortFormProvider linkProvider = new LinkingShortFormProvider(sfp);
    ManchesterOWLSyntaxOWLObjectRendererImpl linked = new ManchesterOWLSyntaxOWLObjectRendererImpl();
    linked.setShortFormProvider(linkProvider);

    List<Explanation<OWLAxiom>> explanations = new ArrayList<>();
    switch (mode) {
      case ENTAILMENT: {
        if (axiomExpression == null || axiomExpression.trim().isEmpty()) {
          throw new IllegalArgumentException(
              "--axiom is required for -M entailment (the axiom to explain, in Manchester syntax)");
        }
        OWLAxiom entailment = parseAxiom(axiomExpression, ontology, sfp);
        checkEntailmentCheckingSupported(reasonerFactory, entailment);
        ExplanationGenerator<OWLAxiom> generator =
            createGeneratorFactory(reasonerFactory).createExplanationGenerator(ontology);
        explanations.addAll(generator.getExplanations(entailment, maxExplanations));
        break;
      }
      case INCONSISTENCY: {
        // Inconsistency needs a dedicated generator: the ordinary satisfiability-based checker
        // refuses to answer any query once the ontology is already inconsistent (HermiT throws
        // InconsistentOntologyException), so we use the library's inconsistency-specific factory.
        ExplanationGenerator<OWLAxiom> generator =
            createInconsistencyGenerator(ontology, reasonerFactory, df);
        OWLAxiom entailment = df.getOWLSubClassOfAxiom(df.getOWLThing(), df.getOWLNothing());
        explanations.addAll(generator.getExplanations(entailment, maxExplanations));
        break;
      }
      case UNSATISFIABILITY: {
        List<OWLClass> unsatisfiable = findUnsatisfiableClasses(ontology, reasonerFactory);
        if (unsatisfiable.isEmpty()) {
          break;
        }
        // The generator extracts a module per entailment, and to do so copies the ontology it
        // was created with - for every unsatisfiable class. Create it with one module for all
        // of them instead: a locality-based module contains every justification of the
        // entailments over its signature, so the explanations are the same, but each per-class
        // copy is small (minutes -> seconds for 1,000 classes in a 400,000-axiom ontology).
        ExplanationGenerator<OWLAxiom> generator = createGeneratorFactory(reasonerFactory)
            .createExplanationGenerator(unsatisfiabilityModule(ontology, unsatisfiable));
        for (OWLClass c : unsatisfiable) {
          OWLAxiom entailment = df.getOWLSubClassOfAxiom(c, df.getOWLNothing());
          explanations.addAll(generator.getExplanations(entailment, maxExplanations));
        }
        break;
      }
      default:
        throw new IllegalStateException("Unhandled mode: " + mode);
    }

    logger.info("Found {} explanation(s).", explanations.size());
    if (explanations.isEmpty()) {
      // ROBOT contract: this exact first line is the sentinel callers test for "nothing to report".
      return new Result("No explanations found.\n", Collections.emptySet());
    }

    // Deterministic ordering (getExplanations returns an unordered Set).
    explanations.sort(Comparator
        .comparing((Explanation<OWLAxiom> e) -> plain.render(e.getEntailment()))
        .thenComparing(Explanation::getSize)
        .thenComparing(e -> plainJoined(e, plain)));

    StringBuilder md = new StringBuilder();

    // 1) One block per explanation: "## <entailment> ##" then the justification axioms, as in
    // ROBOT ordered as a tree: each axiom indented under the one it builds on.
    for (Explanation<OWLAxiom> explanation : explanations) {
      md.append("## ").append(link(explanation.getEntailment(), linked, linkProvider)).append(" ##\n\n");
      List<OWLAxiom> remaining = sortedAxioms(explanation, plain);
      OWLEntity source = subject(explanation.getEntailment()).stream()
          .filter(e -> !e.isTopEntity())
          .findFirst().orElse(null);
      if (source != null) {
        appendTree(md, Set.of(source), remaining, 1, linked, linkProvider);
      }
      // Axioms not reached from the entailment's subject (e.g. disjointness, or everything for
      // an inconsistency, owl:Thing SubClassOf owl:Nothing) are listed at the top level.
      for (OWLAxiom axiom : remaining) {
        md.append("  - ").append(link(axiom, linked, linkProvider)).append("\n");
      }
      md.append("\n");
    }

    // 2) Axiom impact: how many explanations each axiom participates in.
    appendAxiomImpact(md, explanations, ontology, plain, linked, linkProvider);

    // 3) Ontologies that contributed the justification axioms.
    appendOntologiesUsed(md, explanations, ontology);

    Set<OWLAxiom> axioms = new LinkedHashSet<>();
    for (Explanation<OWLAxiom> explanation : explanations) {
      axioms.addAll(explanation.getAxioms());
    }

    return new Result(md.toString(), axioms);
  }

  /** Throws if the reasoner can't compute explanations. */
  static void checkReasoner(OWLReasonerFactory reasonerFactory) {
    // The structural reasoner does no real reasoning: it finds no inconsistency or unsatisfiable
    // class, and for an entailment it reports a wrong justification (not even the same one each
    // time) instead of failing.
    if (reasonerFactory instanceof StructuralReasonerFactory) {
      throw new IllegalArgumentException("The structural reasoner cannot compute explanations. "
          + "Use 'hermit' or 'jfact' instead.");
    }
  }

  private static String link(OWLObject obj, ManchesterOWLSyntaxOWLObjectRendererImpl linked,
      LinkingShortFormProvider linkProvider) {
    return linkProvider.substitute(markdownText(linked.render(obj))).trim();
  }

  private static final Pattern MARKDOWN_SPECIAL = Pattern.compile("[\\\\`*\\[\\]<>]");
  private static final Pattern LINE_BREAK = Pattern.compile("[ \\t]*(\\r\\n?|\\n)[ \\t]*");
  private static final Pattern PLAIN_DESTINATION = Pattern.compile("[^\\s\\p{Cntrl}<>\\\\]+");

  /**
   * Text that Markdown shows as it is, e.g. a label or a literal: the characters that would start
   * a code span, emphasis, a link or HTML are escaped, and line breaks, which could end the list
   * item or start another block, become spaces (as do those of Manchester syntax, which breaks
   * some axioms into two lines). Underscores are kept: within a word, as in IRI fragments, they
   * don't start emphasis.
   */
  static String markdownText(String text) {
    String escaped = MARKDOWN_SPECIAL.matcher(text).replaceAll("\\\\$0");
    return LINE_BREAK.matcher(escaped).replaceAll(" ");
  }

  /**
   * An IRI as a Markdown link destination: in angle brackets if Markdown can't read it as it is,
   * e.g. with an unbalanced parenthesis, which would end the link.
   */
  static String markdownDestination(String iri) {
    if (PLAIN_DESTINATION.matcher(iri).matches() && balancedParentheses(iri)) {
      return iri;
    }
    return "<" + iri.replaceAll("[\\\\<>]", "\\\\$0").replace("\r", "%0D").replace("\n", "%0A")
        + ">";
  }

  private static boolean balancedParentheses(String text) {
    int depth = 0;
    for (char c : text.toCharArray()) {
      if (c == '(') {
        depth++;
      } else if (c == ')' && --depth < 0) {
        return false;
      }
    }
    return depth == 0;
  }

  /**
   * Append, at the given depth, the remaining axioms whose subject is one of the entities, each
   * followed by the axioms about the entities it refers to, one level deeper (Puppy SubClassOf
   * Dog, then Dog SubClassOf Mammal, then Mammal SubClassOf Animal). Placed axioms are removed
   * from remaining, so each axiom appears once, under the first axiom that reaches it.
   */
  private static void appendTree(StringBuilder md, Set<OWLEntity> entities,
      List<OWLAxiom> remaining, int depth, ManchesterOWLSyntaxOWLObjectRendererImpl linked,
      LinkingShortFormProvider linkProvider) {
    List<OWLAxiom> children = new ArrayList<>();
    for (OWLAxiom axiom : remaining) {
      if (subject(axiom).stream().anyMatch(entities::contains)) {
        children.add(axiom);
      }
    }
    remaining.removeAll(children);
    for (OWLAxiom child : children) {
      md.append("  ".repeat(depth)).append("- ").append(link(child, linked, linkProvider))
          .append("\n");
      Set<OWLEntity> referred = new HashSet<>(child.getSignature());
      referred.removeAll(subject(child));
      appendTree(md, referred, remaining, depth + 1, linked, linkProvider);
    }
  }

  /**
   * What an axiom is about: the subclass, the individual of an assertion, the property of a
   * domain, range, characteristic or sub-property axiom, the properties of an inverse or
   * equivalence of properties, the named classes of an equivalence of classes. Empty for axioms
   * without a subject (e.g. disjointness), which are not nested.
   */
  private static Set<OWLEntity> subject(OWLAxiom axiom) {
    if (axiom instanceof OWLSubClassOfAxiom) {
      OWLClassExpression sub = ((OWLSubClassOfAxiom) axiom).getSubClass();
      return sub.isAnonymous() ? Set.of() : Set.of(sub.asOWLClass());
    }
    if (axiom instanceof OWLEquivalentClassesAxiom) {
      return ((OWLEquivalentClassesAxiom) axiom).namedClasses().collect(Collectors.toSet());
    }
    if (axiom instanceof OWLClassAssertionAxiom) {
      OWLIndividual individual = ((OWLClassAssertionAxiom) axiom).getIndividual();
      return individual.isNamed() ? Set.of(individual.asOWLNamedIndividual()) : Set.of();
    }
    if (axiom instanceof OWLPropertyAssertionAxiom) {
      OWLIndividual individual = ((OWLPropertyAssertionAxiom<?, ?>) axiom).getSubject();
      return individual.isNamed() ? Set.of(individual.asOWLNamedIndividual()) : Set.of();
    }
    if (axiom instanceof OWLSubPropertyAxiom) {
      return ((OWLSubPropertyAxiom<?>) axiom).getSubProperty().signature()
          .collect(Collectors.toSet());
    }
    if (axiom instanceof OWLInverseObjectPropertiesAxiom
        || axiom instanceof OWLEquivalentObjectPropertiesAxiom
        || axiom instanceof OWLEquivalentDataPropertiesAxiom) {
      return axiom.signature().collect(Collectors.toSet());
    }
    if (axiom instanceof OWLUnaryPropertyAxiom) {
      return ((OWLUnaryPropertyAxiom<?>) axiom).getProperty().signature()
          .collect(Collectors.toSet());
    }
    return Set.of();
  }

  private static List<OWLAxiom> sortedAxioms(Explanation<OWLAxiom> explanation,
      ManchesterOWLSyntaxOWLObjectRendererImpl plain) {
    List<OWLAxiom> axioms = new ArrayList<>(explanation.getAxioms());
    axioms.sort(Comparator.comparing(plain::render));
    return axioms;
  }

  private static String plainJoined(Explanation<OWLAxiom> explanation,
      ManchesterOWLSyntaxOWLObjectRendererImpl plain) {
    StringBuilder sb = new StringBuilder();
    for (OWLAxiom a : sortedAxioms(explanation, plain)) {
      sb.append(plain.render(a)).append('\n');
    }
    return sb.toString();
  }

  /** "# Axiom Impact" section: axioms grouped by how many explanations they appear in (desc). */
  private static void appendAxiomImpact(StringBuilder md, List<Explanation<OWLAxiom>> explanations,
      OWLOntology ontology, ManchesterOWLSyntaxOWLObjectRendererImpl plain,
      ManchesterOWLSyntaxOWLObjectRendererImpl linked, LinkingShortFormProvider linkProvider) {

    Map<OWLAxiom, Integer> counts = new HashMap<>();
    for (Explanation<OWLAxiom> e : explanations) {
      for (OWLAxiom a : e.getAxioms()) {
        counts.merge(a, 1, Integer::sum);
      }
    }
    Map<Integer, List<OWLAxiom>> byCount = new TreeMap<>(Comparator.reverseOrder());
    for (Map.Entry<OWLAxiom, Integer> en : counts.entrySet()) {
      byCount.computeIfAbsent(en.getValue(), k -> new ArrayList<>()).add(en.getKey());
    }

    md.append("# Axiom Impact \n");
    for (Map.Entry<Integer, List<OWLAxiom>> group : byCount.entrySet()) {
      md.append("## Axioms used ").append(group.getKey()).append(" times\n");
      group.getValue().sort(Comparator.comparing(plain::render));
      for (OWLAxiom axiom : group.getValue()) {
        md.append("- ").append(link(axiom, linked, linkProvider));
        for (String source : sourceOntologies(axiom, ontology)) {
          md.append(" [<").append(source).append(">]");
        }
        md.append("\n");
      }
    }
    md.append("\n\n");
  }

  /** "# Ontologies used" section: the distinct ontologies that assert the justification axioms. */
  private static void appendOntologiesUsed(StringBuilder md,
      List<Explanation<OWLAxiom>> explanations, OWLOntology ontology) {
    Set<OWLAxiom> axioms = new HashSet<>();
    for (Explanation<OWLAxiom> e : explanations) {
      axioms.addAll(e.getAxioms());
    }
    Map<String, String> used = new TreeMap<>();
    for (OWLAxiom axiom : axioms) {
      for (OWLOntology o : ontology.getImportsClosure()) {
        if (containsAxiom(o, axiom)) {
          String iri = ontologyIri(o);
          if (iri != null) {
            used.putIfAbsent(iri, parenthetical(o, iri));
          }
        }
      }
    }
    md.append("# Ontologies used: \n");
    for (Map.Entry<String, String> en : used.entrySet()) {
      md.append("- <").append(en.getKey()).append("> (").append(markdownText(en.getValue()))
          .append(")\n");
    }
  }

  /** IRIs of the ontologies in the imports closure that assert the given axiom. */
  private static List<String> sourceOntologies(OWLAxiom axiom, OWLOntology root) {
    List<String> sources = new ArrayList<>();
    for (OWLOntology o : root.getImportsClosure()) {
      if (containsAxiom(o, axiom)) {
        String iri = ontologyIri(o);
        if (iri != null) {
          sources.add(iri);
        }
      }
    }
    Collections.sort(sources);
    return sources;
  }

  private static boolean containsAxiom(OWLOntology o, OWLAxiom axiom) {
    return o.containsAxiom(axiom, Imports.EXCLUDED, AxiomAnnotations.IGNORE_AXIOM_ANNOTATIONS);
  }

  private static String ontologyIri(OWLOntology o) {
    java.util.Optional<IRI> iri = o.getOntologyID().getOntologyIRI();
    return iri.isPresent() ? iri.get().toString() : null;
  }

  private static String parenthetical(OWLOntology o, String ontologyIri) {
    java.util.Optional<IRI> version = o.getOntologyID().getVersionIRI();
    return version.isPresent() ? version.get().toString() : ontologyIri;
  }

  /**
   * Short-form provider that renders each entity as a unique, quote-safe placeholder token and
   * remembers the "[label](IRI)" Markdown link it stands for. After the Manchester renderer emits
   * a string full of these tokens, {@link #substitute(String)} swaps them for the links - this
   * avoids the Manchester renderer single-quoting a short form that itself contains "[](/:)".
   */
  private static final class LinkingShortFormProvider implements ShortFormProvider {
    private final ShortFormProvider labels;
    private final Map<OWLEntity, String> tokenByEntity = new HashMap<>();
    private final Map<String, String> linkByToken = new LinkedHashMap<>();
    private int counter = 0;

    private static final Pattern TOKEN = Pattern.compile("ENT\\d+END");

    LinkingShortFormProvider(ShortFormProvider labels) {
      this.labels = labels;
    }

    @Override
    public String getShortForm(OWLEntity entity) {
      String token = tokenByEntity.get(entity);
      if (token == null) {
        token = "ENT" + (counter++) + "END";
        tokenByEntity.put(entity, token);
        linkByToken.put(token, "[" + markdownText(labels.getShortForm(entity)) + "]("
            + markdownDestination(entity.getIRI().toString()) + ")");
      }
      return token;
    }

    String substitute(String rendered) {
      // One pass over the rendered text, instead of one replace() per token ever issued.
      return TOKEN.matcher(rendered).replaceAll(m ->
          Matcher.quoteReplacement(linkByToken.getOrDefault(m.group(), m.group())));
    }

    @Override
    public void dispose() {
      // nothing to release
    }
  }

  /**
   * The STAR module (the module type the explanation library uses itself) of the imports closure
   * for the given classes, as a standalone ontology in its own manager.
   */
  private static OWLOntology unsatisfiabilityModule(OWLOntology ontology,
      List<OWLClass> classes) {
    OWLOntologyManager manager = OWLManager.createOWLOntologyManager();
    Set<OWLAxiom> module = new SyntacticLocalityModuleExtractor(
        manager, ontology.axioms(Imports.INCLUDED), ModuleType.STAR)
        .extract(new HashSet<>(classes));
    logger.info("Explaining {} unsatisfiable class(es) on a module of {} of {} axioms.",
        classes.size(), module.size(), ontology.getAxiomCount(Imports.INCLUDED));
    try {
      return manager.createOntology(module);
    } catch (OWLOntologyCreationException e) {
      throw new IllegalStateException("Could not create the module ontology", e);
    }
  }

  /** Named classes the reasoner reports as unsatisfiable (owl:Nothing itself excluded). */
  private static List<OWLClass> findUnsatisfiableClasses(OWLOntology ontology,
      OWLReasonerFactory reasonerFactory) {
    OWLReasoner reasoner = reasonerFactory.createReasoner(ontology);
    try {
      // On an inconsistent ontology getUnsatisfiableClasses() throws, and every class would be
      // unsatisfiable anyway - point the caller at the mode that explains this instead.
      if (!reasoner.isConsistent()) {
        throw new IllegalArgumentException("Ontology is inconsistent, so every class is "
            + "unsatisfiable. Use '-M inconsistency' to explain the inconsistency itself.");
      }
      Node<OWLClass> bottom = reasoner.getUnsatisfiableClasses();
      List<OWLClass> result = new ArrayList<>();
      for (OWLClass c : bottom.getEntities()) {
        if (!c.isOWLNothing()) {
          result.add(c);
        }
      }
      result.sort(Comparator.comparing(c -> c.getIRI().toString()));
      return result;
    } finally {
      reasoner.dispose();
    }
  }

  /**
   * Build a black-box explanation generator factory by hand.
   *
   * We deliberately do NOT use {@code ExplanationManager.createExplanationGeneratorFactory(...)}:
   * in owlexplanation 5.0.0 its default {@link Configuration} constructs the
   * {@link StructuralTypePriorityExpansionStrategy} with a {@code null}
   * {@link InitialEntailmentCheckStrategy}, which then NPEs during expansion. Assembling the
   * configuration ourselves lets us pass {@link InitialEntailmentCheckStrategy#PERFORM}
   * explicitly, which is the intended default.
   */
  private static ExplanationGeneratorFactory<OWLAxiom> createGeneratorFactory(
      OWLReasonerFactory reasonerFactory) {
    java.util.function.Supplier<OWLOntologyManager> managerSupplier =
        OWLManager::createOWLOntologyManager;
    EntailmentCheckerFactory<OWLAxiom> checkerFactory =
        new SatisfiabilityEntailmentCheckerFactory(reasonerFactory, managerSupplier);
    ExpansionStrategy<OWLAxiom> expansionStrategy =
        new StructuralTypePriorityExpansionStrategy<>(
            InitialEntailmentCheckStrategy.PERFORM, managerSupplier);
    ContractionStrategy<OWLAxiom> contractionStrategy = new DivideAndConquerContractionStrategy<>();
    Configuration<OWLAxiom> configuration =
        new Configuration<>(checkerFactory, expansionStrategy, contractionStrategy, managerSupplier);
    return new BlackBoxExplanationGeneratorFactory<>(configuration);
  }

  /**
   * Generator for the INCONSISTENCY mode. Uses the library's inconsistency-specific factory,
   * which (unlike the satisfiability checker) can compute justifications on an ontology that is
   * already inconsistent. The trailing {@code 0L} is the per-query timeout in milliseconds
   * (0 = no timeout).
   */
  private static ExplanationGenerator<OWLAxiom> createInconsistencyGenerator(
      OWLOntology ontology, OWLReasonerFactory reasonerFactory, OWLDataFactory df) {
    java.util.function.Supplier<OWLOntologyManager> managerSupplier =
        OWLManager::createOWLOntologyManager;
    // the last argument is the time limit of the generator's reasoners, in ms: JFact enforces it
    // (HermiT ignores 0), and neither reason nor explain has a time limit
    InconsistentOntologyExplanationGeneratorFactory factory =
        new InconsistentOntologyExplanationGeneratorFactory(
            reasonerFactory, df, managerSupplier, Long.MAX_VALUE);
    return factory.createExplanationGenerator(ontology);
  }

  /**
   * Reject an axiom the reasoner can't check: ELK, for example, answers "not entailed" for a
   * TransitiveObjectProperty axiom, which would read as "No explanations found". Whether a type
   * is supported doesn't depend on the ontology, so an empty one is used to ask.
   */
  private static void checkEntailmentCheckingSupported(OWLReasonerFactory reasonerFactory,
      OWLAxiom axiom) {
    OWLReasoner reasoner;
    try {
      reasoner = reasonerFactory.createReasoner(
          OWLManager.createOWLOntologyManager().createOntology());
    } catch (OWLOntologyCreationException e) {
      throw new IllegalStateException(e);
    }
    try {
      if (!reasoner.isEntailmentCheckingSupported(axiom.getAxiomType())) {
        // Not getReasonerName(): ELK takes it from the jar's manifest, which is this jar's.
        throw new IllegalArgumentException("The selected reasoner can't check "
            + axiom.getAxiomType() + " axioms; use hermit or jfact.");
      }
    } finally {
      reasoner.dispose();
    }
  }

  private static OWLAxiom parseAxiom(String expression, OWLOntology ontology, ShortFormProvider sfp) {
    ManchesterOWLSyntaxParser parser = OWLManager.createManchesterParser();
    parser.setDefaultOntology(ontology);
    // Names are labels or IRI fragments: an entity with a label (e.g. only in another language)
    // can still be named by its fragment.
    OWLEntityChecker byLabel = new ShortFormEntityChecker(
        new BidirectionalShortFormProviderAdapter(
            ontology.getOWLOntologyManager(), ontology.getImportsClosure(), sfp));
    OWLEntityChecker byFragment = new ShortFormEntityChecker(
        new BidirectionalShortFormProviderAdapter(
            ontology.getOWLOntologyManager(), ontology.getImportsClosure(),
            new SimpleShortFormProvider()));
    parser.setOWLEntityChecker(new FirstMatchEntityChecker(byLabel, byFragment));
    parser.setStringToParse(expression);
    try {
      return parser.parseAxiom();
    } catch (RuntimeException e) {
      throw new IllegalArgumentException(
          "Could not parse --axiom as a Manchester-syntax axiom: \"" + expression + "\"", e);
    }
  }

  /**
   * Resolves a name with the first checker that knows it. A name may be in single quotes, as
   * Manchester syntax writes names with spaces, e.g. 'Vegetarian Pizza'.
   */
  private static final class FirstMatchEntityChecker implements OWLEntityChecker {
    private final OWLEntityChecker first;
    private final OWLEntityChecker second;

    FirstMatchEntityChecker(OWLEntityChecker first, OWLEntityChecker second) {
      this.first = first;
      this.second = second;
    }

    private <T> T find(String name,
        java.util.function.BiFunction<OWLEntityChecker, String, T> get) {
      String unquoted = name.length() > 1 && name.startsWith("'") && name.endsWith("'")
          ? name.substring(1, name.length() - 1)
          : name;
      T found = get.apply(first, unquoted);
      return found != null ? found : get.apply(second, unquoted);
    }

    @Override
    public OWLClass getOWLClass(String name) {
      return find(name, OWLEntityChecker::getOWLClass);
    }

    @Override
    public OWLObjectProperty getOWLObjectProperty(String name) {
      return find(name, OWLEntityChecker::getOWLObjectProperty);
    }

    @Override
    public OWLDataProperty getOWLDataProperty(String name) {
      return find(name, OWLEntityChecker::getOWLDataProperty);
    }

    @Override
    public OWLNamedIndividual getOWLIndividual(String name) {
      return find(name, OWLEntityChecker::getOWLIndividual);
    }

    @Override
    public OWLDatatype getOWLDatatype(String name) {
      return find(name, OWLEntityChecker::getOWLDatatype);
    }

    @Override
    public OWLAnnotationProperty getOWLAnnotationProperty(String name) {
      return find(name, OWLEntityChecker::getOWLAnnotationProperty);
    }
  }

  /**
   * A short-form provider that prefers rdfs:label (falling back to the IRI fragment), so the
   * rendered Markdown is human-readable rather than a wall of full IRIs.
   */
  private static ShortFormProvider createShortFormProvider(OWLOntology ontology) {
    OWLOntologyManager manager = ontology.getOWLOntologyManager();
    OWLDataFactory df = manager.getOWLDataFactory();
    List<OWLAnnotationProperty> labelProps =
        Collections.singletonList(df.getRDFSLabel());
    Map<OWLAnnotationProperty, List<String>> langMap = Collections.emptyMap();
    return new AnnotationValueShortFormProvider(
        labelProps, langMap, manager, new SimpleShortFormProvider());
  }
}
