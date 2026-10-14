package com.eccenca.reasoner.emr;


import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.semanticweb.owlapi.model.AddImport;
import org.semanticweb.owlapi.model.AxiomType;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLAxiom;
import org.semanticweb.owlapi.model.OWLClass;
import org.semanticweb.owlapi.model.OWLClassExpression;
import org.semanticweb.owlapi.model.OWLDataFactory;
import org.semanticweb.owlapi.model.OWLDataProperty;
import org.semanticweb.owlapi.model.OWLDataPropertyExpression;
import org.semanticweb.owlapi.model.OWLEquivalentClassesAxiom;
import org.semanticweb.owlapi.model.OWLLiteral;
import org.semanticweb.owlapi.model.OWLNamedIndividual;
import org.semanticweb.owlapi.model.OWLObjectProperty;
import org.semanticweb.owlapi.model.OWLObjectPropertyExpression;
import org.semanticweb.owlapi.model.OWLObjectSomeValuesFrom;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyChange;
import org.semanticweb.owlapi.model.OWLOntologyCreationException;
import org.semanticweb.owlapi.model.OWLOntologyID;
import org.semanticweb.owlapi.model.OWLOntologyManager;
import org.semanticweb.owlapi.model.SetOntologyID;
import org.semanticweb.owlapi.model.UnknownOWLOntologyException;
import org.semanticweb.owlapi.model.parameters.Imports;
import org.semanticweb.owlapi.reasoner.AxiomNotInProfileException;
import org.semanticweb.owlapi.reasoner.BufferingMode;
import org.semanticweb.owlapi.reasoner.ClassExpressionNotInProfileException;
import org.semanticweb.owlapi.reasoner.FreshEntitiesException;
import org.semanticweb.owlapi.reasoner.FreshEntityPolicy;
import org.semanticweb.owlapi.reasoner.InconsistentOntologyException;
import org.semanticweb.owlapi.reasoner.IndividualNodeSetPolicy;
import org.semanticweb.owlapi.reasoner.InferenceType;
import org.semanticweb.owlapi.reasoner.Node;
import org.semanticweb.owlapi.reasoner.NodeSet;
import org.semanticweb.owlapi.reasoner.OWLReasoner;
import org.semanticweb.owlapi.reasoner.OWLReasonerConfiguration;
import org.semanticweb.owlapi.reasoner.OWLReasonerFactory;
import org.semanticweb.owlapi.reasoner.ReasonerInterruptedException;
import org.semanticweb.owlapi.reasoner.SimpleConfiguration;
import org.semanticweb.owlapi.reasoner.TimeOutException;
import org.semanticweb.owlapi.reasoner.UnsupportedEntailmentTypeException;
import org.semanticweb.owlapi.reasoner.impl.OWLClassNode;
import org.semanticweb.owlapi.reasoner.impl.OWLClassNodeSet;
import org.semanticweb.owlapi.reasoner.impl.OWLNamedIndividualNodeSet;
import org.semanticweb.owlapi.reasoner.impl.OWLReasonerBase;
import org.semanticweb.owlapi.util.Version;

import java.util.Optional;

/**
 * This wraps an existing reasoner to query anonymous superclasses (see
 * {@link #getSuperClassExpressions}).
 * 
 * It works by materializing expressions of the form "R some Y" as
 * equivalence axioms prior to reasoning.
 * 
 * After reasoning, it can retrieve these anonymous superclasses.
 * 
 * Currently limited to a single level of nesting - in principle it could be extended
 * to expressions of depth k
 * 
 * In terms of performance the biggest impact are the number of {@link OWLObjectProperty} 
 * for which the materialization is required. 
 * It is usually *NOT* recommended to use all properties of an ontology signature.
 * 
 * The helper classes standing for the expressions are left out of the answers of the OWLReasoner
 * methods: they answer as if there were none (the helper definitions entail nothing new about
 * the other classes), so axiom generators give the same axioms before and after materializing.
 * 
 * @author cjm
 *
 */
public class ExpressionMaterializingReasoner extends OWLReasonerBase {

	private OWLReasoner wrappedReasoner;

	private final OWLDataFactory dataFactory;
	private final OWLOntology rootOntology;
	private final OWLOntology expandedOntology;
	/** The root ontology's ID before this reasoner gave an anonymous root an IRI, else null. */
	private OWLOntologyID originalRootId;
	final OWLOntologyManager manager;
	final Set<OWLObjectProperty> cachedProperties;
	private final Map<OWLClass,OWLObjectSomeValuesFrom> cxMap;
	
	private boolean includeImports = false;


	protected ExpressionMaterializingReasoner(OWLOntology rootOntology, 
			OWLReasonerFactory reasonerFactory,
			OWLReasonerConfiguration configuration, BufferingMode bufferingMode) {
		super(rootOntology, configuration, bufferingMode);
		try {
			this.rootOntology = rootOntology;
			manager = rootOntology.getOWLOntologyManager();
			dataFactory = manager.getOWLDataFactory();
			expandedOntology = createExpandedOntologyStub(rootOntology);
			if (BufferingMode.NON_BUFFERING == bufferingMode) {
				wrappedReasoner = reasonerFactory.createNonBufferingReasoner(expandedOntology, configuration);
			}
			else {
				wrappedReasoner = reasonerFactory.createReasoner(expandedOntology, configuration);
			}
			
			
		} catch (UnknownOWLOntologyException e) {
			throw new RuntimeException("Could not setup reasoner", e);
		} catch (OWLOntologyCreationException e) {
			throw new RuntimeException("Could not setup reasoner", e);
		}
		cachedProperties = new HashSet<OWLObjectProperty>();
		cxMap = new HashMap<OWLClass, OWLObjectSomeValuesFrom>();
	}

	/**
	 * @param rootOntology
	 * @return ontology
	 * @throws OWLOntologyCreationException
	 */
	private OWLOntology createExpandedOntologyStub(OWLOntology rootOntology)
			throws OWLOntologyCreationException {
		OWLOntology expandedOntology = manager.createOntology(IRI.generateDocumentIRI());
		IRI rootOntologyIRI;
		OWLOntologyID rootId = rootOntology.getOntologyID();
		Optional<IRI> optional = rootId.getOntologyIRI();
		if (optional.isPresent()) {
			rootOntologyIRI = optional.get();
		}
		else {
			// The expanded ontology imports the root by IRI, so an anonymous root needs one for
			// now. dispose() gives the root its original (anonymous) ID back.
			originalRootId = rootId;
			rootOntologyIRI = IRI.generateDocumentIRI();
			manager.applyChange(new SetOntologyID(rootOntology, rootOntologyIRI));
		}
		AddImport ai = new AddImport(expandedOntology, 
				dataFactory.getOWLImportsDeclaration(rootOntologyIRI));
		manager.applyChange(ai);
		return expandedOntology;
	}

	public ExpressionMaterializingReasoner(OWLOntology ont, OWLReasonerFactory reasonerFactory) {
		this(ont, reasonerFactory, new SimpleConfiguration(), BufferingMode.BUFFERING);
	}
	
	public ExpressionMaterializingReasoner(OWLOntology ont, OWLReasonerFactory reasonerFactory, BufferingMode bufferingMode) {
		this(ont, reasonerFactory, new SimpleConfiguration(), bufferingMode);
	}

	public OWLReasoner getWrappedReasoner() {
		return wrappedReasoner;
	}

	/**
	 * @param includeImports
	 */
	public void setIncludeImports(boolean includeImports) {
		this.includeImports = includeImports;
	}
	
	/**
	 * @return boolean
	 */
	public boolean isIncludeImports() {
		return includeImports;
	}
	
	/**
	 * Materialize expressions for all classes and properties in the ontology signature.
	 * 
	 * @see ExpressionMaterializingReasoner#setIncludeImports(boolean) if it should include imports
	 */
	public void materializeExpressions() {
		materializeExpressions(rootOntology.getObjectPropertiesInSignature(Imports.fromBoolean(includeImports)));
	}

	/**
	 * Materialize expressions for a collection of properties and all classes in the ontology signature.
	 * 
	 * @param properties
	 * @see ExpressionMaterializingReasoner#setIncludeImports(boolean) if it should include imports
	 */
	public void materializeExpressions(Collection<OWLObjectProperty> properties) {
		for (OWLObjectProperty p : properties) {
			if (cachedProperties.contains(p)){
				continue;
			}
			// Not materializeExpressions(p): it flushes, i.e. reclassifies, after every property.
			materializeExpressionsInternal(p);
		}
		flush();
	}

	/**
	 * Materialize expressions a property and all classes in the ontology signature.
	 * 
	 * @param p
	 * @see ExpressionMaterializingReasoner#setIncludeImports(boolean) if it should include imports
	 */
	public void materializeExpressions(OWLObjectProperty p) {
		if (cachedProperties.contains(p))
			return;
		materializeExpressionsInternal(p);
		flush();
	}
	
	private void materializeExpressionsInternal(OWLObjectProperty p) {
		for (OWLClass baseClass : rootOntology.getClassesInSignature(Imports.fromBoolean(includeImports))) {
			// only materialize for non-helper classes
			if (cxMap.containsKey(baseClass)) {
				continue;
			}
			OWLObjectSomeValuesFrom x = dataFactory.getOWLObjectSomeValuesFrom(p, baseClass);
			IRI xciri = IRI.create(baseClass.getIRI()+"__"+saveIRItoString(p.getIRI()));
			OWLClass xc = dataFactory.getOWLClass(xciri);
			OWLEquivalentClassesAxiom eca = dataFactory.getOWLEquivalentClassesAxiom(xc, x);
			cxMap.put(xc, x);
			manager.addAxiom(expandedOntology, eca);
			manager.addAxiom(expandedOntology, dataFactory.getOWLDeclarationAxiom(xc));
		}
		cachedProperties.add(p);
	}
	
	private CharSequence saveIRItoString(IRI iri) {
		StringBuilder sb = new StringBuilder();
		String s = iri.toString();
		for (int i = 0; i < s.length(); i++) {
			char c = s.charAt(i);
			if (c == ':' || c == '/') {
				c = '_';
			}
			sb.append(c);
		}
		return sb;
	}

	public Set<OWLClassExpression> getSuperClassExpressions(OWLClassExpression ce,
			boolean direct) throws InconsistentOntologyException,
			ClassExpressionNotInProfileException, FreshEntitiesException,
			ReasonerInterruptedException, TimeOutException {

		Set<OWLClassExpression> ces = new HashSet<OWLClassExpression>();
		wrappedReasoner.flush();
		for (OWLClass c : wrappedReasoner.getSuperClasses(ce, direct).getFlattened()) {
			if (cxMap.containsKey(c)) {
				ces.add(cxMap.get(c));
			}
			else {
				ces.add(c);
			}
		}
		return ces;
	}

	public String getReasonerName() {
		return "Expression Materializing Reasoner";
	}

	public Version getReasonerVersion() {
		return wrappedReasoner.getReasonerVersion();
	}

	public BufferingMode getBufferingMode() {
		return wrappedReasoner.getBufferingMode();
	}

	public void flush() {
		// In non-buffering mode OWLReasonerBase calls flush() on every ontology change, including
		// the ones the constructor itself makes before the wrapped reasoner exists.
		if (wrappedReasoner != null) {
			wrappedReasoner.flush();
		}
	}

	public List<OWLOntologyChange> getPendingChanges() {
		return wrappedReasoner.getPendingChanges();
	}

	public Set<OWLAxiom> getPendingAxiomAdditions() {
		return wrappedReasoner.getPendingAxiomAdditions();
	}

	public Set<OWLAxiom> getPendingAxiomRemovals() {
		return wrappedReasoner.getPendingAxiomRemovals();
	}

	/** The ontology this reasoner was created for, not the one with the helper classes. */
	public OWLOntology getRootOntology() {
		return rootOntology;
	}

	public void interrupt() {
		wrappedReasoner.interrupt();
	}

	public void precomputeInferences(InferenceType... inferenceTypes)
			throws ReasonerInterruptedException, TimeOutException,
			InconsistentOntologyException {
		wrappedReasoner.precomputeInferences(inferenceTypes);
	}

	public boolean isPrecomputed(InferenceType inferenceType) {
		return wrappedReasoner.isPrecomputed(inferenceType);
	}

	public Set<InferenceType> getPrecomputableInferenceTypes() {
		return wrappedReasoner.getPrecomputableInferenceTypes();
	}

	public boolean isConsistent() throws ReasonerInterruptedException,
	TimeOutException {
		return wrappedReasoner.isConsistent();
	}

	public boolean isSatisfiable(OWLClassExpression classExpression)
			throws ReasonerInterruptedException, TimeOutException,
			ClassExpressionNotInProfileException, FreshEntitiesException,
			InconsistentOntologyException {
		return wrappedReasoner.isSatisfiable(classExpression);
	}

	public Node<OWLClass> getUnsatisfiableClasses()
			throws ReasonerInterruptedException, TimeOutException,
			InconsistentOntologyException {
		return withoutHelpers(wrappedReasoner.getUnsatisfiableClasses());
	}

	public boolean isEntailed(OWLAxiom axiom)
			throws ReasonerInterruptedException,
			UnsupportedEntailmentTypeException, TimeOutException,
			AxiomNotInProfileException, FreshEntitiesException,
			InconsistentOntologyException {
		return wrappedReasoner.isEntailed(axiom);
	}

	public boolean isEntailed(Set<? extends OWLAxiom> axioms)
			throws ReasonerInterruptedException,
			UnsupportedEntailmentTypeException, TimeOutException,
			AxiomNotInProfileException, FreshEntitiesException,
			InconsistentOntologyException {
		return wrappedReasoner.isEntailed(axioms);
	}

	public boolean isEntailmentCheckingSupported(AxiomType<?> axiomType) {
		return wrappedReasoner.isEntailmentCheckingSupported(axiomType);
	}

	/** Whether the class is a helper class, standing for an expression "p some X". */
	private boolean isHelper(OWLClass c) {
		return cxMap.containsKey(c);
	}

	private Node<OWLClass> withoutHelpers(Node<OWLClass> node) {
		if (cxMap.isEmpty()) {
			return node;
		}
		return new OWLClassNode(node.entities().filter(c -> !isHelper(c)));
	}

	/** The nodes without helper classes; a node of only helper classes is left out. */
	private NodeSet<OWLClass> withoutHelpers(NodeSet<OWLClass> nodes) {
		if (cxMap.isEmpty()) {
			return nodes;
		}
		return new OWLClassNodeSet(
				nodes.nodes().map(this::withoutHelpers).filter(node -> node.getSize() > 0));
	}

	/**
	 * The direct ones among all superclasses (of a class, an individual, a property's domain...):
	 * those not above another one. With the helper classes left out, the direct superclasses of
	 * the wrapped reasoner may be helpers only, e.g. "p some X" below a domain of p.
	 */
	private NodeSet<OWLClass> lowest(NodeSet<OWLClass> superClasses) {
		Set<OWLClass> above = new HashSet<OWLClass>();
		for (Node<OWLClass> node : superClasses) {
			above.addAll(wrappedReasoner.getSuperClasses(node.getRepresentativeElement(), false)
					.getFlattened());
		}
		return new OWLClassNodeSet(
				superClasses.nodes().filter(node -> !above.contains(node.getRepresentativeElement())));
	}

	/** The direct ones among all subclasses: those not below another one. */
	private NodeSet<OWLClass> highest(NodeSet<OWLClass> subClasses) {
		Set<OWLClass> below = new HashSet<OWLClass>();
		for (Node<OWLClass> node : subClasses) {
			below.addAll(wrappedReasoner.getSubClasses(node.getRepresentativeElement(), false)
					.getFlattened());
		}
		return new OWLClassNodeSet(
				subClasses.nodes().filter(node -> !below.contains(node.getRepresentativeElement())));
	}

	public Node<OWLClass> getTopClassNode() {
		return withoutHelpers(wrappedReasoner.getTopClassNode());
	}

	public Node<OWLClass> getBottomClassNode() {
		return withoutHelpers(wrappedReasoner.getBottomClassNode());
	}

	public NodeSet<OWLClass> getSubClasses(OWLClassExpression ce, boolean direct)
			throws ReasonerInterruptedException, TimeOutException,
			FreshEntitiesException, InconsistentOntologyException,
			ClassExpressionNotInProfileException {
		if (cxMap.isEmpty()) {
			return wrappedReasoner.getSubClasses(ce, direct);
		}
		NodeSet<OWLClass> all = withoutHelpers(wrappedReasoner.getSubClasses(ce, false));
		return direct ? highest(all) : all;
	}

	public NodeSet<OWLClass> getSuperClasses(OWLClassExpression ce,
			boolean direct) throws InconsistentOntologyException,
			ClassExpressionNotInProfileException, FreshEntitiesException,
			ReasonerInterruptedException, TimeOutException {
		if (cxMap.isEmpty()) {
			return wrappedReasoner.getSuperClasses(ce, direct);
		}
		NodeSet<OWLClass> all = withoutHelpers(wrappedReasoner.getSuperClasses(ce, false));
		return direct ? lowest(all) : all;
	}

	public Node<OWLClass> getEquivalentClasses(OWLClassExpression ce)
			throws InconsistentOntologyException,
			ClassExpressionNotInProfileException, FreshEntitiesException,
			ReasonerInterruptedException, TimeOutException {
		return withoutHelpers(wrappedReasoner.getEquivalentClasses(ce));
	}

	public NodeSet<OWLClass> getDisjointClasses(OWLClassExpression ce)
			throws ReasonerInterruptedException, TimeOutException,
			FreshEntitiesException, InconsistentOntologyException {
		return withoutHelpers(wrappedReasoner.getDisjointClasses(ce));
	}

	public Node<OWLObjectPropertyExpression> getTopObjectPropertyNode() {
		return wrappedReasoner.getTopObjectPropertyNode();
	}

	public Node<OWLObjectPropertyExpression> getBottomObjectPropertyNode() {
		return wrappedReasoner.getBottomObjectPropertyNode();
	}

	public NodeSet<OWLObjectPropertyExpression> getSubObjectProperties(
			OWLObjectPropertyExpression pe, boolean direct)
					throws InconsistentOntologyException, FreshEntitiesException,
					ReasonerInterruptedException, TimeOutException {
		return wrappedReasoner.getSubObjectProperties(pe, direct);
	}

	public NodeSet<OWLObjectPropertyExpression> getSuperObjectProperties(
			OWLObjectPropertyExpression pe, boolean direct)
					throws InconsistentOntologyException, FreshEntitiesException,
					ReasonerInterruptedException, TimeOutException {
		return wrappedReasoner.getSuperObjectProperties(pe, direct);
	}

	public Node<OWLObjectPropertyExpression> getEquivalentObjectProperties(
			OWLObjectPropertyExpression pe)
					throws InconsistentOntologyException, FreshEntitiesException,
					ReasonerInterruptedException, TimeOutException {
		return wrappedReasoner.getEquivalentObjectProperties(pe);
	}

	public NodeSet<OWLObjectPropertyExpression> getDisjointObjectProperties(
			OWLObjectPropertyExpression pe)
					throws InconsistentOntologyException, FreshEntitiesException,
					ReasonerInterruptedException, TimeOutException {
		return wrappedReasoner.getDisjointObjectProperties(pe);
	}

	public Node<OWLObjectPropertyExpression> getInverseObjectProperties(
			OWLObjectPropertyExpression pe)
					throws InconsistentOntologyException, FreshEntitiesException,
					ReasonerInterruptedException, TimeOutException {
		return wrappedReasoner.getInverseObjectProperties(pe);
	}

	public NodeSet<OWLClass> getObjectPropertyDomains(
			OWLObjectPropertyExpression pe, boolean direct)
					throws InconsistentOntologyException, FreshEntitiesException,
					ReasonerInterruptedException, TimeOutException {
		if (cxMap.isEmpty()) {
			return wrappedReasoner.getObjectPropertyDomains(pe, direct);
		}
		NodeSet<OWLClass> all = withoutHelpers(wrappedReasoner.getObjectPropertyDomains(pe, false));
		return direct ? lowest(all) : all;
	}

	public NodeSet<OWLClass> getObjectPropertyRanges(
			OWLObjectPropertyExpression pe, boolean direct)
					throws InconsistentOntologyException, FreshEntitiesException,
					ReasonerInterruptedException, TimeOutException {
		if (cxMap.isEmpty()) {
			return wrappedReasoner.getObjectPropertyRanges(pe, direct);
		}
		NodeSet<OWLClass> all = withoutHelpers(wrappedReasoner.getObjectPropertyRanges(pe, false));
		return direct ? lowest(all) : all;
	}

	public Node<OWLDataProperty> getTopDataPropertyNode() {
		return wrappedReasoner.getTopDataPropertyNode();
	}

	public Node<OWLDataProperty> getBottomDataPropertyNode() {
		return wrappedReasoner.getBottomDataPropertyNode();
	}

	public NodeSet<OWLDataProperty> getSubDataProperties(OWLDataProperty pe,
			boolean direct) throws InconsistentOntologyException,
			FreshEntitiesException, ReasonerInterruptedException,
			TimeOutException {
		return wrappedReasoner.getSubDataProperties(pe, direct);
	}

	public NodeSet<OWLDataProperty> getSuperDataProperties(OWLDataProperty pe,
			boolean direct) throws InconsistentOntologyException,
			FreshEntitiesException, ReasonerInterruptedException,
			TimeOutException {
		return wrappedReasoner.getSuperDataProperties(pe, direct);
	}

	public Node<OWLDataProperty> getEquivalentDataProperties(OWLDataProperty pe)
			throws InconsistentOntologyException, FreshEntitiesException,
			ReasonerInterruptedException, TimeOutException {
		return wrappedReasoner.getEquivalentDataProperties(pe);
	}

	public NodeSet<OWLDataProperty> getDisjointDataProperties(
			OWLDataPropertyExpression pe) throws InconsistentOntologyException,
			FreshEntitiesException, ReasonerInterruptedException,
			TimeOutException {
		return wrappedReasoner.getDisjointDataProperties(pe);
	}

	public NodeSet<OWLClass> getDataPropertyDomains(OWLDataProperty pe,
			boolean direct) throws InconsistentOntologyException,
			FreshEntitiesException, ReasonerInterruptedException,
			TimeOutException {
		if (cxMap.isEmpty()) {
			return wrappedReasoner.getDataPropertyDomains(pe, direct);
		}
		NodeSet<OWLClass> all = withoutHelpers(wrappedReasoner.getDataPropertyDomains(pe, false));
		return direct ? lowest(all) : all;
	}

	public NodeSet<OWLClass> getTypes(OWLNamedIndividual ind, boolean direct)
			throws InconsistentOntologyException, FreshEntitiesException,
			ReasonerInterruptedException, TimeOutException {
		if (cxMap.isEmpty()) {
			return wrappedReasoner.getTypes(ind, direct);
		}
		NodeSet<OWLClass> all = withoutHelpers(wrappedReasoner.getTypes(ind, false));
		return direct ? lowest(all) : all;
	}

	public NodeSet<OWLNamedIndividual> getInstances(OWLClassExpression ce,
			boolean direct) throws InconsistentOntologyException,
			ClassExpressionNotInProfileException, FreshEntitiesException,
			ReasonerInterruptedException, TimeOutException {
		if (cxMap.isEmpty() || !direct) {
			return wrappedReasoner.getInstances(ce, direct);
		}
		// The direct instances are those of no named subclass: one of a helper may be direct.
		Set<OWLNamedIndividual> below = new HashSet<OWLNamedIndividual>();
		for (Node<OWLClass> node : withoutHelpers(wrappedReasoner.getSubClasses(ce, false))) {
			below.addAll(wrappedReasoner.getInstances(node.getRepresentativeElement(), false)
					.getFlattened());
		}
		return new OWLNamedIndividualNodeSet(wrappedReasoner.getInstances(ce, false).nodes()
				.filter(node -> !below.contains(node.getRepresentativeElement())));
	}

	public NodeSet<OWLNamedIndividual> getObjectPropertyValues(
			OWLNamedIndividual ind, OWLObjectPropertyExpression pe)
					throws InconsistentOntologyException, FreshEntitiesException,
					ReasonerInterruptedException, TimeOutException {
		return wrappedReasoner.getObjectPropertyValues(ind, pe);
	}

	public Set<OWLLiteral> getDataPropertyValues(OWLNamedIndividual ind,
			OWLDataProperty pe) throws InconsistentOntologyException,
			FreshEntitiesException, ReasonerInterruptedException,
			TimeOutException {
		return wrappedReasoner.getDataPropertyValues(ind, pe);
	}

	public Node<OWLNamedIndividual> getSameIndividuals(OWLNamedIndividual ind)
			throws InconsistentOntologyException, FreshEntitiesException,
			ReasonerInterruptedException, TimeOutException {
		return wrappedReasoner.getSameIndividuals(ind);
	}

	public NodeSet<OWLNamedIndividual> getDifferentIndividuals(
			OWLNamedIndividual ind) throws InconsistentOntologyException,
			FreshEntitiesException, ReasonerInterruptedException,
			TimeOutException {
		return wrappedReasoner.getDifferentIndividuals(ind);
	}

	public long getTimeOut() {
		return wrappedReasoner.getTimeOut();
	}

	public FreshEntityPolicy getFreshEntityPolicy() {
		return wrappedReasoner.getFreshEntityPolicy();
	}

	public IndividualNodeSetPolicy getIndividualNodeSetPolicy() {
		return wrappedReasoner.getIndividualNodeSetPolicy();
	}

	/**
	 * Disposes the wrapped reasoner and undoes this reasoner's changes to the manager: the
	 * helper ontology is removed and an anonymous root ontology gets its original ID back.
	 */
	public void dispose() {
		wrappedReasoner.dispose();
		super.dispose();
		manager.removeOntology(expandedOntology);
		if (originalRootId != null) {
			manager.applyChange(new SetOntologyID(rootOntology, originalRootId));
			originalRootId = null;
		}
	}

	@Override
	protected void handleChanges(Set<OWLAxiom> addAxioms,
			Set<OWLAxiom> removeAxioms) {
		// this is intentionally empty
		/*
		 * the changes should be handled by the original reasoner already,
		 * as it should be a listener of the same ontology manager.
		 */

	}


}
