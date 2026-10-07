package com.eccenca.reasoner;

import org.semanticweb.owlapi.model.*;
import org.semanticweb.owlapi.reasoner.Node;
import org.semanticweb.owlapi.reasoner.OWLReasoner;
import org.semanticweb.owlapi.util.*;

import java.util.*;

/**
 * Helper methods for working with OWL reasoners.
 */
public class ReasonerHelper {

    /**
     * Get inferred axiom generators based on the provided list and direct flag.
     */
    public static List<InferredAxiomGenerator<? extends OWLAxiom>> getInferredAxiomGenerators(
            List<String> axGenerators, boolean direct) {
        List<InferredAxiomGenerator<? extends OWLAxiom>> gens = new ArrayList<>();

        if (axGenerators == null || axGenerators.isEmpty()) {
            if (direct) {
                gens.add(new InferredSubClassAxiomGenerator());
            } else {
                gens.add(new InferredSubClassAxiomGeneratorIncludingIndirect());
            }
            return gens;
        }

        for (String ax : axGenerators) {
            gens.add(getInferredAxiomGenerator(ax, direct));
        }

        return gens;
    }

    /**
     * Get an axiom generator by name.
     */
    private static InferredAxiomGenerator<? extends OWLAxiom> getInferredAxiomGenerator(
            String axGenerator, boolean direct) {
        switch (axGenerator.toLowerCase()) {
            case "subclass":
            case "":
                return direct ? new InferredSubClassAxiomGenerator()
                        : new InferredSubClassAxiomGeneratorIncludingIndirect();
            case "disjointclasses":
                return new InferredDisjointClassesAxiomGenerator();
            case "equivalentclass":
                return new InferredEquivalentClassAxiomGenerator();
            case "datapropertycharacteristic":
                return new InferredDataPropertyCharacteristicAxiomGenerator();
            case "equivalentdataproperties":
                return new InferredEquivalentDataPropertiesAxiomGenerator();
            case "subdataproperty":
                return direct ? new InferredSubDataPropertyAxiomGenerator()
                        : new InferredSubDataPropertyAxiomGeneratorIncludingIndirect();
            case "classassertion":
                return direct ? new InferredClassAssertionAxiomGeneratorDirect()
                        : new InferredClassAssertionAxiomGenerator();
            case "propertyassertion":
                return new InferredPropertyAssertionGenerator();
            case "equivalentobjectproperty":
                return new InferredEquivalentObjectPropertyAxiomGenerator();
            case "inverseobjectproperties":
                return new InferredInverseObjectPropertiesAxiomGenerator();
            case "objectpropertycharacteristic":
                return new InferredObjectPropertyCharacteristicAxiomGeneratorWithTransitivity();
            case "objectpropertyrange":
                return new InferredObjectPropertyRangeAxiomGenerator();
            case "objectpropertydomain":
                return new InferredObjectPropertyDomainAxiomGenerator();
            case "subobjectproperty":
                return direct ? new InferredSubObjectPropertyAxiomGenerator()
                        : new InferredSubObjectPropertyAxiomGeneratorIncludingIndirect();
            default:
                throw new IllegalArgumentException("Unknown axiom generator: " + axGenerator);
        }
    }

    /**
     * Object property characteristic generator that also infers transitivity.
     *
     * OWLAPI's InferredObjectPropertyCharacteristicAxiomGenerator only checks transitivity for
     * simple properties - the check sits inside its "if (simple(property))" block, together with
     * the characteristics that OWL 2 DL restricts to simple properties (functional, inverse
     * functional, asymmetric, irreflexive). But a property that is transitive (or equivalent to a
     * transitive one) is non-simple by definition, so transitivity was never inferred. This runs
     * OWLAPI's own transitivity check for every property in addition.
     */
    private static class InferredObjectPropertyCharacteristicAxiomGeneratorWithTransitivity
            extends InferredObjectPropertyCharacteristicAxiomGenerator {
        @Override
        protected void addAxioms(OWLObjectProperty entity, OWLReasoner reasoner,
                OWLDataFactory df, Set<OWLObjectPropertyCharacteristicAxiom> result,
                Set<OWLObjectPropertyExpression> nonSimpleProperties) {
            super.addAxioms(entity, reasoner, df, result, nonSimpleProperties);
            addTransitiveAxiomIfEntailed(entity, reasoner, df, result);
        }
    }

    /**
     * Direct-only class assertion axiom generator.
     *
     * NOTE: OWLAPI5's InferredEntityAxiomGenerator#addAxioms takes an extra OWLDataFactory
     * parameter compared to OWLAPI4 - the override signature below must include it or this
     * silently stops being an override (and falls back to indirect-inclusive behaviour).
     */
    private static class InferredClassAssertionAxiomGeneratorDirect
            extends InferredClassAssertionAxiomGenerator {
        @Override
        protected void addAxioms(OWLNamedIndividual entity, OWLReasoner reasoner,
                OWLDataFactory df, Set<OWLClassAssertionAxiom> toReasionAxioms) {
            for (Node<OWLClass> node : reasoner.getTypes(entity, true)) {
                // JFact can return an empty node here. getRepresentativeElement() would throw,
                // and InferredOntologyGenerator would drop this generator's whole output.
                if (node.getSize() > 0) {
                    toReasionAxioms.add(df.getOWLClassAssertionAxiom(
                            node.getRepresentativeElement(), entity));
                }
            }
        }
    }

    /**
     * Subclass generator including indirect (transitive) superclasses.
     *
     * OWLAPI itself only ships a direct-only InferredSubClassAxiomGenerator - there is no
     * built-in "including indirect" variant, so this reimplements the same shape using
     * getSuperClasses(entity, false), which returns the full (direct + transitive) ancestor
     * set per the OWLReasoner contract.
     */
    private static class InferredSubClassAxiomGeneratorIncludingIndirect
            extends InferredClassAxiomGenerator<OWLSubClassOfAxiom> {
        @Override
        protected void addAxioms(OWLClass entity, OWLReasoner reasoner, OWLDataFactory df,
                Set<OWLSubClassOfAxiom> toReturn) {
            if (entity.isOWLNothing()) {
                return;
            }
            // An unsatisfiable class is a subclass of every class; emit C ⊑ owl:Nothing instead
            // of one axiom per class in the ontology (as OWLAPI's direct generator does).
            if (!reasoner.isSatisfiable(entity)) {
                toReturn.add(df.getOWLSubClassOfAxiom(entity, df.getOWLNothing()));
                return;
            }
            for (OWLClass superClass : reasoner.getSuperClasses(entity, false).getFlattened()) {
                if (!entity.equals(superClass)) {
                    toReturn.add(df.getOWLSubClassOfAxiom(entity, superClass));
                }
            }
        }

        @Override
        public String getLabel() {
            return "Subclasses (including indirect)";
        }
    }

    /**
     * Sub-object-property generator including indirect (transitive) super-properties.
     *
     * NOTE: InferredObjectPropertyAxiomGenerator (unlike InferredClassAxiomGenerator) declares
     * its 4-arg addAxioms as final and instead requires overriding a 5-arg addAxioms that also
     * receives the set of non-simple (per the OWL 2 property hierarchy / regularity rules)
     * object properties - confirmed from the real OWLAPI5 source of
     * InferredObjectPropertyAxiomGenerator/InferredSubObjectPropertyAxiomGenerator. We don't
     * need that set here (OWLAPI's own generator only uses it to dodge a known HermiT edge
     * case), so it's simply unused.
     */
    private static class InferredSubObjectPropertyAxiomGeneratorIncludingIndirect
            extends InferredObjectPropertyAxiomGenerator<OWLSubObjectPropertyOfAxiom> {
        @Override
        protected void addAxioms(OWLObjectProperty entity, OWLReasoner reasoner, OWLDataFactory dataFactory,
                Set<OWLSubObjectPropertyOfAxiom> result, Set<OWLObjectPropertyExpression> nonSimpleProperties) {
            reasoner.getSuperObjectProperties(entity, false).entities().forEach(superProperty -> {
                if (!entity.equals(superProperty)) {
                    result.add(dataFactory.getOWLSubObjectPropertyOfAxiom(entity, superProperty));
                }
            });
        }

        @Override
        public String getLabel() {
            return "Sub object properties (including indirect)";
        }
    }

    /**
     * Sub-data-property generator including indirect (transitive) super-properties - the data
     * property counterpart of the object property generator above. OWLAPI's built-in
     * InferredSubDataPropertyAxiomGenerator only emits direct super-properties.
     */
    private static class InferredSubDataPropertyAxiomGeneratorIncludingIndirect
            extends InferredDataPropertyAxiomGenerator<OWLSubDataPropertyOfAxiom> {
        @Override
        protected void addAxioms(OWLDataProperty entity, OWLReasoner reasoner, OWLDataFactory dataFactory,
                Set<OWLSubDataPropertyOfAxiom> result) {
            reasoner.getSuperDataProperties(entity, false).entities().forEach(superProperty -> {
                if (!entity.equals(superProperty)) {
                    result.add(dataFactory.getOWLSubDataPropertyOfAxiom(entity, superProperty));
                }
            });
        }

        @Override
        public String getLabel() {
            return "Sub data properties (including indirect)";
        }
    }

    /**
     * Object property range generator. OWLAPI does not ship a built-in generator for this
     * axiom type (only subclass/equivalence/characteristic/inverse/sub-property generators
     * exist), so this is a custom implementation driven directly by the reasoner's
     * getObjectPropertyRanges(pe, direct) method. Same 5-arg override requirement as above.
     */
    private static class InferredObjectPropertyRangeAxiomGenerator
            extends InferredObjectPropertyAxiomGenerator<OWLObjectPropertyRangeAxiom> {
        @Override
        protected void addAxioms(OWLObjectProperty entity, OWLReasoner reasoner, OWLDataFactory dataFactory,
                Set<OWLObjectPropertyRangeAxiom> result, Set<OWLObjectPropertyExpression> nonSimpleProperties) {
            reasoner.getObjectPropertyRanges(entity, true).entities()
                    .forEach(range -> result.add(dataFactory.getOWLObjectPropertyRangeAxiom(entity, range)));
        }

        @Override
        public String getLabel() {
            return "Object property ranges";
        }
    }

    /**
     * Object property domain generator - same rationale as the range generator above, driven
     * by the reasoner's getObjectPropertyDomains(pe, direct) method.
     */
    private static class InferredObjectPropertyDomainAxiomGenerator
            extends InferredObjectPropertyAxiomGenerator<OWLObjectPropertyDomainAxiom> {
        @Override
        protected void addAxioms(OWLObjectProperty entity, OWLReasoner reasoner, OWLDataFactory dataFactory,
                Set<OWLObjectPropertyDomainAxiom> result, Set<OWLObjectPropertyExpression> nonSimpleProperties) {
            reasoner.getObjectPropertyDomains(entity, true).entities()
                    .forEach(domain -> result.add(dataFactory.getOWLObjectPropertyDomainAxiom(entity, domain)));
        }

        @Override
        public String getLabel() {
            return "Object property domains";
        }
    }
}
