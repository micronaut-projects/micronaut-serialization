/*
 * Copyright 2017-2026 original authors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.micronaut.serde.support;

import io.micronaut.context.BeanDependencyGraph;
import io.micronaut.context.BeanDependencyGraph.BeanDependency;
import io.micronaut.context.BeanRegistration;
import io.micronaut.core.annotation.Internal;
import io.micronaut.inject.BeanDefinition;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Finds, in the dependency graph of a development context, the singletons that hold through a provider what recreating
 * a bean destroys, and the order to recreate them in. Used by {@link DevelopmentSerdeReloader} only, before anything is
 * destroyed, while the graph still records what each bean received.
 *
 * <p>The nodes of the graph are matched as the graph matches them, a definition with the qualifier its bean is
 * registered under, by comparing the {@link BeanDependency edges} the graph returns, which are equal when they join the
 * same nodes in the same way: an {@code @EachBean} member is then found whichever definition object stands for it.</p>
 *
 * @author graemerocher
 * @since 3.3.0
 */
@Internal
final class ProviderHolders {

    private final BeanDependencyGraph graph;
    private final List<BeanRegistration<?>> singletons;

    /**
     * @param graph The dependency graph
     * @param singletons The active singletons of the context
     */
    ProviderHolders(BeanDependencyGraph graph, Collection<? extends BeanRegistration<?>> singletons) {
        this.graph = graph;
        this.singletons = List.copyOf(singletons);
    }

    /**
     * The holders of each of the beans about to be recreated (see {@link #holdersOf(BeanRegistration)}).
     *
     * @param recreated The registrations of the beans about to be recreated
     * @return The holders of each, in the order of the registrations
     */
    List<List<BeanRegistration<?>>> holdersOf(List<? extends BeanRegistration<?>> recreated) {
        List<List<BeanRegistration<?>>> holders = new ArrayList<>(recreated.size());
        for (BeanRegistration<?> registration : recreated) {
            holders.add(holdersOf(registration));
        }
        return holders;
    }

    /**
     * The singletons that hold, through a provider, the bean of a registration or a bean that recreating it destroys,
     * and are not destroyed with it. A singleton that owns an instance of another scope, such as a prototype it
     * received, holds what that instance holds. A holder found is destroyed with its own dependents when it is
     * recreated, and those may be held through a provider in turn, so the search goes on until it finds no new holder.
     *
     * @param recreated The registration of the bean about to be recreated
     * @return The holders, in the order they were found
     */
    List<BeanRegistration<?>> holdersOf(BeanRegistration<?> recreated) {
        Edges edges = new Edges();
        edges.destroy(recreated);
        List<BeanRegistration<?>> holders = new ArrayList<>();
        boolean found = true;
        while (found) {
            found = false;
            for (BeanRegistration<?> registration : singletons) {
                if (registration.bean() != recreated.bean() && !contains(holders, registration) && edges.holds(registration)) {
                    holders.add(registration);
                    edges.destroy(registration);
                    found = true;
                }
            }
        }
        return holders;
    }

    /**
     * Orders holders so that each is recreated after the holders whose recreation destroys something it holds through a
     * provider: a holder recreated first could otherwise resolve, and keep, a bean a later recreation retires. Holders
     * that hold each other keep the order they are given in.
     *
     * @param found The holders of each recreated bean, as {@link #holdersOf(List)} found them
     * @return The beans of the holders, each once, in the order to recreate them
     */
    List<Object> recreationOrder(List<List<BeanRegistration<?>>> found) {
        List<BeanRegistration<?>> holders = new ArrayList<>();
        for (List<BeanRegistration<?>> each : found) {
            for (BeanRegistration<?> holder : each) {
                if (!contains(holders, holder)) {
                    holders.add(holder);
                }
            }
        }
        List<Set<BeanDependency>> heldEdges = new ArrayList<>(holders.size());
        for (BeanRegistration<?> holder : holders) {
            Edges edges = new Edges();
            edges.destroy(holder);
            heldEdges.add(edges.held);
        }
        List<BeanRegistration<?>> remaining = new ArrayList<>(holders);
        List<Object> ordered = new ArrayList<>(holders.size());
        while (!remaining.isEmpty()) {
            BeanRegistration<?> next = firstReady(holders, heldEdges, remaining);
            remaining.remove(next);
            ordered.add(next.bean());
        }
        return ordered;
    }

    private BeanRegistration<?> firstReady(List<BeanRegistration<?>> holders, List<Set<BeanDependency>> heldEdges, List<BeanRegistration<?>> remaining) {
        for (BeanRegistration<?> candidate : remaining) {
            if (!waitsForAnother(candidate, holders, heldEdges, remaining)) {
                return candidate;
            }
        }
        // the remaining holders hold each other: the order they were found in
        return remaining.get(0);
    }

    private boolean waitsForAnother(BeanRegistration<?> candidate, List<BeanRegistration<?>> holders, List<Set<BeanDependency>> heldEdges, List<BeanRegistration<?>> remaining) {
        Collection<BeanDependency> received = graph.dependenciesOf(candidate);
        for (int i = 0; i < holders.size(); i++) {
            BeanRegistration<?> other = holders.get(i);
            if (other != candidate && contains(remaining, other) && intersects(received, heldEdges.get(i))) {
                return true;
            }
        }
        return false;
    }

    private static boolean intersects(Collection<BeanDependency> received, Set<BeanDependency> edges) {
        for (BeanDependency dependency : received) {
            if (edges.contains(dependency)) {
                return true;
            }
        }
        return false;
    }

    private static boolean contains(List<BeanRegistration<?>> registrations, BeanRegistration<?> registration) {
        for (BeanRegistration<?> candidate : registrations) {
            if (candidate.bean() == registration.bean()) {
                return true;
            }
        }
        return false;
    }

    /**
     * The edges into what recreating some beans destroys: those of a bean that received a destroyed bean itself,
     * which is destroyed with it, and those through which a bean holds one through a provider, which is not.
     */
    private final class Edges {

        /**
         * Edges whose dependent receives a destroyed bean itself: the dependent is destroyed with it.
         */
        private final Set<BeanDependency> destroying = new HashSet<>();
        /**
         * Edges through which a singleton holds a destroyed bean through a provider, directly or through an instance
         * of another scope it owns: the singleton is not destroyed, and keeps what it resolved.
         */
        private final Set<BeanDependency> held = new HashSet<>();

        void destroy(BeanRegistration<?> registration) {
            visit(registration.getBeanDefinition());
            for (BeanDefinition<?> dependent : graph.transitiveDependentsOf(registration)) {
                visit(dependent);
            }
        }

        boolean holds(BeanRegistration<?> registration) {
            Collection<BeanDependency> received = graph.dependenciesOf(registration);
            return !intersects(received, destroying) && intersects(received, held);
        }

        private void visit(BeanDefinition<?> destroyed) {
            for (BeanDependency dependency : graph.dependentsOf(destroyed)) {
                if (dependency.lazy()) {
                    hold(dependency);
                } else {
                    destroying.add(dependency);
                }
            }
        }

        private void hold(BeanDependency dependency) {
            if (!held.add(dependency) || dependency.dependent().isSingleton()) {
                return;
            }
            // an instance of another scope, such as a prototype, belongs to the beans that received it
            for (BeanDependency owner : graph.dependentsOf(dependency.dependent())) {
                if (!owner.lazy()) {
                    hold(owner);
                }
            }
        }
    }
}
