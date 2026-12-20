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

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Deque;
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
     * received, itself or from a provider, holds what that instance holds. A holder found is destroyed with its own dependents when it is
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
     * Orders holders so that each is recreated after the holders whose recreation destroys something it resolves through
     * a provider: a holder recreated first could otherwise resolve, and keep, a bean a later recreation retires. What a
     * holder resolves includes what the beans it builds again as it is created resolve: an instance of another scope,
     * or a singleton the recreations destroy, which is created again when the holder asks for it. Holders that wait for
     * each other are recreated together, in the order they are given in, before the holders that wait for any of them.
     *
     * @param recreated The registrations of the beans recreated before the holders
     * @param found The holders of each recreated bean, as {@link #holdersOf(List)} found them
     * @return The beans of the holders, each once, in the order to recreate them
     */
    List<Object> recreationOrder(List<? extends BeanRegistration<?>> recreated, List<List<BeanRegistration<?>>> found) {
        List<BeanRegistration<?>> holders = new ArrayList<>();
        for (List<BeanRegistration<?>> each : found) {
            for (BeanRegistration<?> holder : each) {
                if (!contains(holders, holder)) {
                    holders.add(holder);
                }
            }
        }
        Edges destroyed = new Edges();
        recreated.forEach(destroyed::destroy);
        holders.forEach(destroyed::destroy);
        int count = holders.size();
        List<Set<BeanDependency>> heldEdges = new ArrayList<>(count);
        List<Set<BeanDependency>> resolvedEdges = new ArrayList<>(count);
        for (BeanRegistration<?> holder : holders) {
            Edges edges = new Edges();
            edges.destroy(holder);
            heldEdges.add(edges.held);
            resolvedEdges.add(resolvedBy(holder, destroyed));
        }
        boolean[][] waits = new boolean[count][count];
        for (int i = 0; i < count; i++) {
            for (int j = 0; j < count; j++) {
                waits[i][j] = i != j && intersects(resolvedEdges.get(i), heldEdges.get(j));
            }
        }
        List<Integer> remaining = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            remaining.add(i);
        }
        List<Object> ordered = new ArrayList<>(count);
        while (!remaining.isEmpty()) {
            List<Integer> next = firstReady(waits, remaining);
            remaining.removeAll(next);
            next.forEach(i -> ordered.add(holders.get(i).bean()));
        }
        return ordered;
    }

    /**
     * The first of the remaining holders that waits, directly or not, only for holders that wait for it in turn, with
     * those, in the order they remain in: none of them waits for a holder outside them. A holder that waits for none is
     * returned alone.
     */
    private static List<Integer> firstReady(boolean[][] waits, List<Integer> remaining) {
        for (int candidate : remaining) {
            Set<Integer> awaited = awaited(waits, remaining, candidate);
            if (waitedForInTurn(waits, remaining, candidate, awaited)) {
                List<Integer> group = new ArrayList<>();
                for (int each : remaining) {
                    if (each == candidate || awaited.contains(each)) {
                        group.add(each);
                    }
                }
                return group;
            }
        }
        // not reached: the holders that wait only for each other, of which there are always some, form such a group
        return List.of(remaining.get(0));
    }

    private static boolean waitedForInTurn(boolean[][] waits, List<Integer> remaining, int candidate, Set<Integer> awaited) {
        for (int other : awaited) {
            if (other != candidate && !awaited(waits, remaining, other).contains(candidate)) {
                return false;
            }
        }
        return true;
    }

    private static Set<Integer> awaited(boolean[][] waits, List<Integer> remaining, int holder) {
        Set<Integer> awaited = new HashSet<>();
        Deque<Integer> pending = new ArrayDeque<>();
        pending.add(holder);
        while (!pending.isEmpty()) {
            int current = pending.remove();
            for (int other : remaining) {
                if (waits[current][other] && awaited.add(other)) {
                    pending.add(other);
                }
            }
        }
        return awaited;
    }

    /**
     * The edges through which a holder, and the beans it builds again as it is created, receive their dependencies:
     * a dependency that is not a singleton, or one that the recreations destroy, is built again when it is asked for,
     * and resolves its own.
     */
    private Set<BeanDependency> resolvedBy(BeanRegistration<?> holder, Edges destroyed) {
        Set<BeanDependency> resolved = new HashSet<>();
        Deque<BeanDependency> pending = new ArrayDeque<>(graph.dependenciesOf(holder));
        while (!pending.isEmpty()) {
            BeanDependency dependency = pending.remove();
            if (resolved.add(dependency)) {
                BeanDefinition<?> built = dependency.dependency();
                Collection<BeanDependency> received = graph.dependenciesOf(built);
                if (!built.isSingleton() || intersects(received, destroyed.destroying)) {
                    pending.addAll(received);
                }
            }
        }
        return resolved;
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
            // an instance of another scope, such as a prototype, belongs to the beans that received it, itself or from a
            // provider whose instance they may keep
            for (BeanDependency owner : graph.dependentsOf(dependency.dependent())) {
                hold(owner);
            }
        }
    }
}
