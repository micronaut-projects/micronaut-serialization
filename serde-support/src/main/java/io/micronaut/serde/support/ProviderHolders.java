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
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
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
     * or a singleton the recreations destroy, which is created again when the holder asks for it.
     *
     * <p>Holders that wait for each other, through providers, form one group, recreated together (see
     * {@link #retiredWith(List, Collection)}), before the holders that wait for any of them: none of them can be rebuilt first
     * without the risk of resolving another not rebuilt yet. A holder that waits for no other forms a group alone.</p>
     *
     * @param recreated The registrations of the beans recreated before the holders
     * @param found The holders of each recreated bean, as {@link #holdersOf(List)} found them
     * @return The groups of holders, each holder in one, in the order to recreate them, the members of a group in the
     * order they are given in
     */
    List<List<BeanRegistration<?>>> recreationOrder(List<? extends BeanRegistration<?>> recreated, List<List<BeanRegistration<?>>> found) {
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
        List<List<BeanRegistration<?>>> ordered = new ArrayList<>();
        for (List<Integer> group : new Groups(waits).ordered) {
            List<BeanRegistration<?>> members = new ArrayList<>(group.size());
            group.forEach(i -> members.add(holders.get(i)));
            ordered.add(members);
        }
        return ordered;
    }

    /**
     * The singletons to destroy so that holders that wait for each other are all retired before any of them is created
     * again: the holders, and the singletons that received one of them, directly or not, other than through a
     * provider, each before what it received. Recreating them one by one would let the first resolve, through a provider,
     * and keep, another that is retired just after.
     *
     * <p>The singletons are those active when the group is retired, rather than those this search was given: one the
     * recreations before destroyed may have been created again since, on top of a holder of the group.</p>
     *
     * @param members The holders of a group of {@link #recreationOrder(List, List)}
     * @param active The singletons active now
     * @return The registrations to destroy, in the order to destroy them
     */
    List<BeanRegistration<?>> retiredWith(List<BeanRegistration<?>> members, Collection<? extends BeanRegistration<?>> active) {
        Edges edges = new Edges();
        members.forEach(edges::destroy);
        List<BeanRegistration<?>> remaining = new ArrayList<>();
        for (BeanRegistration<?> registration : active) {
            if (!contains(members, registration) && intersects(graph.dependenciesOf(registration), edges.destroying)) {
                remaining.add(registration);
            }
        }
        remaining.addAll(members);
        List<Set<BeanDependency>> received = new ArrayList<>(remaining.size());
        List<Set<BeanDependency>> receivedEagerly = new ArrayList<>(remaining.size());
        for (BeanRegistration<?> registration : remaining) {
            received.add(receivedBy(registration, false));
            receivedEagerly.add(receivedBy(registration, true));
        }
        List<BeanRegistration<?>> retired = new ArrayList<>(remaining.size());
        while (!remaining.isEmpty()) {
            // a bean received through a provider only orders the beans that nothing received itself: a dependent that
            // received a bean itself is always destroyed before it, as its pre-destroy may use it
            int next = firstNotReceived(remaining, received);
            if (next < 0) {
                next = Math.max(firstNotReceived(remaining, receivedEagerly), 0);
            }
            retired.add(remaining.remove(next));
            received.remove(next);
            receivedEagerly.remove(next);
        }
        return retired;
    }

    private int firstNotReceived(List<BeanRegistration<?>> remaining, List<Set<BeanDependency>> received) {
        for (int i = 0; i < remaining.size(); i++) {
            if (!receivedByAnother(i, remaining, received)) {
                return i;
            }
        }
        return -1;
    }

    /**
     * The edges through which a singleton received its dependencies, and through which the instances of another
     * scope it owns, such as a prototype, itself or from a provider, received theirs: those are destroyed with it, and
     * may use what they received as they are. Eagerly, only what it, and the instances it received themselves, received
     * themselves, at every step: an instance resolved from a provider, and what it received, may only order beans that
     * nothing received themselves.
     *
     * @param registration The singleton
     * @param eagerly Whether to follow only the edges of beans received themselves
     * @return The edges
     */
    private Set<BeanDependency> receivedBy(BeanRegistration<?> registration, boolean eagerly) {
        Set<BeanDependency> received = new HashSet<>();
        Deque<BeanDependency> pending = new ArrayDeque<>(graph.dependenciesOf(registration));
        while (!pending.isEmpty()) {
            BeanDependency dependency = pending.remove();
            if ((eagerly && dependency.lazy()) || !received.add(dependency)) {
                continue;
            }
            BeanDefinition<?> owned = dependency.dependency();
            if (!owned.isSingleton()) {
                pending.addAll(graph.dependenciesOf(owned));
            }
        }
        return received;
    }

    private boolean receivedByAnother(int candidate, List<BeanRegistration<?>> remaining, List<Set<BeanDependency>> received) {
        Collection<BeanDependency> into = graph.dependentsOf(remaining.get(candidate));
        for (int i = 0; i < remaining.size(); i++) {
            if (i != candidate && intersects(received.get(i), into)) {
                return true;
            }
        }
        return false;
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

    private static boolean intersects(Collection<BeanDependency> received, Collection<BeanDependency> edges) {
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

    /**
     * The strongly connected components of the holders, by what each waits for, computed once: a component is
     * completed only once every component its members wait for is, so the components come in the order to recreate
     * them, each one's members in the order they are given in.
     */
    private static final class Groups {

        private final boolean[][] waits;
        private final int[] index;
        private final int[] low;
        private final boolean[] onStack;
        private final Deque<Integer> stack = new ArrayDeque<>();
        private final List<List<Integer>> ordered = new ArrayList<>();
        private int next;

        Groups(boolean[][] waits) {
            this.waits = waits;
            this.index = new int[waits.length];
            this.low = new int[waits.length];
            this.onStack = new boolean[waits.length];
            Arrays.fill(index, -1);
            for (int i = 0; i < waits.length; i++) {
                if (index[i] < 0) {
                    connect(i);
                }
            }
        }

        private void connect(int holder) {
            index[holder] = next;
            low[holder] = next;
            next++;
            stack.push(holder);
            onStack[holder] = true;
            for (int other = 0; other < waits.length; other++) {
                if (!waits[holder][other]) {
                    continue;
                }
                if (index[other] < 0) {
                    connect(other);
                    low[holder] = Math.min(low[holder], low[other]);
                } else if (onStack[other]) {
                    low[holder] = Math.min(low[holder], index[other]);
                }
            }
            if (low[holder] == index[holder]) {
                List<Integer> group = new ArrayList<>();
                int member;
                do {
                    member = stack.pop();
                    onStack[member] = false;
                    group.add(member);
                } while (member != holder);
                Collections.sort(group);
                ordered.add(group);
            }
        }
    }
}
