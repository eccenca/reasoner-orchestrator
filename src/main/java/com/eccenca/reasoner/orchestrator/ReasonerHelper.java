package com.eccenca.reasoner.orchestrator;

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
                gens.add(new InferredSubClassAxiomGeneratorWithoutNothing());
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
        switch (axGenerator.toLowerCase(Locale.ROOT)) {
            case "subclass":
            case "":
                return direct ? new InferredSubClassAxiomGeneratorWithoutNothing()
                        : new InferredSubClassAxiomGeneratorIncludingIndirect();
            case "disjointclasses":
                return new InferredDisjointClassesAxiomGeneratorOfTwoClasses();
            case "equivalentclass":
                return new InferredEquivalentClassAxiomGenerator();
            case "datapropertycharacteristic":
                return new InferredDataPropertyCharacteristicAxiomGenerator();
            case "equivalentdataproperties":
                return new InferredEquivalentDataPropertiesAxiomGenerator();
            case "subdataproperty":
                return direct ? new InferredSubDataPropertyAxiomGeneratorWithoutTop()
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
            case "sameindividual":
                return new InferredSameIndividualAxiomGenerator();
            case "datapropertydomain":
                return new InferredDataPropertyDomainAxiomGenerator();
            case "subobjectproperty":
                return direct ? new InferredSubObjectPropertyAxiomGeneratorWithoutTop()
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
     * OWLAPI's own transitivity check for the properties that are non-simple anyway instead.
     *
     * A simple property can only be transitive vacuously: when no chain of it can exist (pizza's
     * isToppingOf, from toppings to pizzas, which are disjoint; JFact infers that, HermiT does
     * not). Inferring that would make it non-simple, and OWL 2 DL forbids non-simple properties
     * to be functional, asymmetric etc.: the output together with the ontology would no longer
     * be OWL 2 DL, and HermiT or JFact reject it ("Non simple role used as simple").
     */
    private static class InferredObjectPropertyCharacteristicAxiomGeneratorWithTransitivity
            extends InferredObjectPropertyCharacteristicAxiomGenerator {
        @Override
        protected void addAxioms(OWLObjectProperty entity, OWLReasoner reasoner,
                OWLDataFactory df, Set<OWLObjectPropertyCharacteristicAxiom> result,
                Set<OWLObjectPropertyExpression> nonSimpleProperties) {
            super.addAxioms(entity, reasoner, df, result, nonSimpleProperties);
            if (nonSimpleProperties.contains(entity)) {
                addTransitiveAxiomIfEntailed(entity, reasoner, df, result);
            } else {
                result.remove(df.getOWLTransitiveObjectPropertyAxiom(entity));
            }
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
            // Every class of each direct node: equivalent classes (e.g. wine's DryWhiteWine and
            // WhiteTableWine) are all direct types. JFact can return an empty node here, which
            // simply adds nothing.
            for (Node<OWLClass> node : reasoner.getTypes(entity, true)) {
                for (OWLClass type : node.getEntities()) {
                    toReasionAxioms.add(df.getOWLClassAssertionAxiom(type, entity));
                }
            }
        }
    }

    /**
     * Disjoint classes generator that only states the disjointness of two different classes.
     *
     * OWLAPI's generator adds DisjointClasses(c, d) for every class d the reasoner reports
     * disjoint with c. The structural reasoner reports c itself, and OWLAPI's data factory
     * "repairs" the resulting single-class axiom to DisjointClasses(c, owl:Thing) - c is empty,
     * which is wrong. Disjointness with owl:Nothing holds for every class; it is left out too.
     */
    private static class InferredDisjointClassesAxiomGeneratorOfTwoClasses
            extends InferredDisjointClassesAxiomGenerator {
        @Override
        protected void addAxioms(OWLClass entity, OWLReasoner reasoner, OWLDataFactory df,
                Set<OWLDisjointClassesAxiom> result) {
            if (entity.isOWLNothing()) {
                return;
            }
            reasoner.getDisjointClasses(entity).entities()
                    .filter(other -> !other.equals(entity) && !other.isOWLNothing())
                    .forEach(other -> result.add(df.getOWLDisjointClassesAxiom(entity, other)));
        }
    }

    /**
     * OWLAPI's direct sub-object-property generator, without the tautology p ⊑ owl:topObjectProperty.
     */
    private static class InferredSubObjectPropertyAxiomGeneratorWithoutTop
            extends InferredSubObjectPropertyAxiomGenerator {
        @Override
        protected void addAxioms(OWLObjectProperty entity, OWLReasoner reasoner, OWLDataFactory df,
                Set<OWLSubObjectPropertyOfAxiom> result,
                Set<OWLObjectPropertyExpression> nonSimpleProperties) {
            super.addAxioms(entity, reasoner, df, result, nonSimpleProperties);
            result.remove(df.getOWLSubObjectPropertyOfAxiom(entity, df.getOWLTopObjectProperty()));
        }
    }

    /**
     * OWLAPI's direct sub-data-property generator, without the tautology p ⊑ owl:topDataProperty.
     */
    private static class InferredSubDataPropertyAxiomGeneratorWithoutTop
            extends InferredSubDataPropertyAxiomGenerator {
        @Override
        protected void addAxioms(OWLDataProperty entity, OWLReasoner reasoner, OWLDataFactory df,
                Set<OWLSubDataPropertyOfAxiom> result) {
            super.addAxioms(entity, reasoner, df, result);
            result.remove(df.getOWLSubDataPropertyOfAxiom(entity, df.getOWLTopDataProperty()));
        }
    }

    /**
     * OWLAPI's direct subclass generator, without the tautology owl:Nothing ⊑ owl:Nothing: it
     * states C ⊑ owl:Nothing for every unsatisfiable class C, owl:Nothing included. The
     * generator including indirect superclasses leaves owl:Nothing out too.
     */
    private static class InferredSubClassAxiomGeneratorWithoutNothing
            extends InferredSubClassAxiomGenerator {
        @Override
        protected void addAxioms(OWLClass entity, OWLReasoner reasoner, OWLDataFactory df,
                Set<OWLSubClassOfAxiom> result) {
            if (!entity.isOWLNothing()) {
                super.addAxioms(entity, reasoner, df, result);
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
                if (!entity.equals(superProperty) && !superProperty.isOWLTopObjectProperty()) {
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
                if (!entity.equals(superProperty) && !superProperty.isOWLTopDataProperty()) {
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
            // owl:Thing is every property's range: a tautology, as ROBOT's generator skips it.
            reasoner.getObjectPropertyRanges(entity, true).entities()
                    .filter(range -> !range.isOWLThing())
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
                    .filter(domain -> !domain.isOWLThing())
                    .forEach(domain -> result.add(dataFactory.getOWLObjectPropertyDomainAxiom(entity, domain)));
        }

        @Override
        public String getLabel() {
            return "Object property domains";
        }
    }

    /**
     * Same-individual generator: owl:sameAs between individuals the reasoner finds identical,
     * e.g. through a functional or inverse functional property or a key. OWLAPI has no generator
     * for this. Pairwise, so that an asserted owl:sameAs pair is recognized as a duplicate.
     */
    private static class InferredSameIndividualAxiomGenerator
            extends InferredIndividualAxiomGenerator<OWLSameIndividualAxiom> {
        @Override
        protected void addAxioms(OWLNamedIndividual entity, OWLReasoner reasoner,
                OWLDataFactory dataFactory, Set<OWLSameIndividualAxiom> result) {
            reasoner.getSameIndividuals(entity).entities()
                    .filter(other -> !other.equals(entity))
                    .forEach(other -> result.add(dataFactory.getOWLSameIndividualAxiom(entity, other)));
        }

        @Override
        public String getLabel() {
            return "Same individuals";
        }
    }

    /**
     * Data property domain generator - the data property counterpart of the object property
     * domain generator, driven by the reasoner's getDataPropertyDomains(p, direct). OWLAPI's
     * reasoner interface has no query for data property ranges, so there is no range generator.
     */
    private static class InferredDataPropertyDomainAxiomGenerator
            extends InferredDataPropertyAxiomGenerator<OWLDataPropertyDomainAxiom> {
        @Override
        protected void addAxioms(OWLDataProperty entity, OWLReasoner reasoner,
                OWLDataFactory dataFactory, Set<OWLDataPropertyDomainAxiom> result) {
            reasoner.getDataPropertyDomains(entity, true).entities()
                    .filter(domain -> !domain.isOWLThing())
                    .forEach(domain -> result.add(dataFactory.getOWLDataPropertyDomainAxiom(entity, domain)));
        }

        @Override
        public String getLabel() {
            return "Data property domains";
        }
    }
}
