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
package io.micronaut.serde.support.util;

import io.micronaut.core.annotation.Internal;
import io.micronaut.serde.exceptions.SerdeException;
import org.jspecify.annotations.Nullable;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.BooleanSupplier;

/**
 * Coordinates cold-start runtime bean initialization across deserialization and serialization registries.
 *
 * <p>No lock is held while constructing beans or invoking property/custom serde initialization, so independent
 * registries and unrelated types initialize concurrently without blocking each other (including when a custom
 * serde delegates cold work to a worker thread). A short metadata lock coordinates per-key ownership waves:</p>
 *
 * <ul>
 *     <li>All beans created or initialized during an active call graph on a thread belong to that thread's
 *     {@link Wave}, even across nested registries.</li>
 *     <li>Publication of both {@code initialized} flags and cache entries is deferred while a bean depends on
 *     an enclosing unfinished scope (cycles or uninitialized structural claims). Once a nested scope finishes
 *     as a self-contained closed subgraph with no unresolved enclosing dependencies, its beans are published
 *     immediately and waiting threads are woken; any failed nested scope rolls back and evicts only its own
 *     subtree.</li>
 *     <li>Concurrent threads reaching a key claimed by another wave wait on a condition until that claim is
 *     published or evicted, or the wave finishes. If waiting would create a cross-wave cycle (e.g. opposite-order
 *     nested registries), the detecting wave rolls back its claims, waits for the blocking claim or wave, and
 *     retries cleanly.</li>
 * </ul>
 *
 * @since 3.3.0
 */
@Internal
public final class BeanInitializations {

    private static final BeanInitializations INSTANCE = new BeanInitializations();
    private static final ThreadLocal<@Nullable Wave> CURRENT_WAVE = new ThreadLocal<>();

    private final ReentrantLock stateLock = new ReentrantLock();
    private final Condition stateChanged = stateLock.newCondition();

    private BeanInitializations() {
    }

    /**
     * Returns the shared runtime bean initialization coordinator.
     *
     * @return The coordinator instance
     */
    public static BeanInitializations instance() {
        return INSTANCE;
    }

    /**
     * Returns whether the current thread is inside an active bean initialization wave.
     *
     * @return {@code true} if the current thread owns an active initialization wave
     */
    public boolean isActiveOnCurrentThread() {
        Wave wave = CURRENT_WAVE.get();
        return wave != null && wave.scopeDepth > 0;
    }

    /**
     * Records that every bean currently initializing on the current thread's active wave depends on a
     * document-bound bean, preserving document-binding propagation even across separate contexts or
     * cached published lookups.
     *
     * @param source The document-bound bean
     */
    public void recordDocumentBoundActive(BeanNode source) {
        Wave wave = CURRENT_WAVE.get();
        if (wave != null && !wave.active.isEmpty()) {
            for (BeanNode activeBean : wave.active) {
                if (activeBean != source) {
                    wave.inheritedDocumentBounds.add(activeBean);
                }
            }
        }
    }

    /**
     * Resolves a bean from {@code publishedMap}, or claims, constructs, and optionally initializes it
     * within the current thread's wave without holding any lock during user or introspection callbacks.
     *
     * @param inProgressMap The per-registry in-progress claims map (guarded by the coordinator's state lock)
     * @param publishedMap  The per-registry published concurrent cache
     * @param key           The cache key
     * @param creator       Creates a new bean instance if none is cached or claimed
     * @param initializer   Initializes the bean's properties within the active wave
     * @param initialize    Whether to initialize the bean's properties in this call
     * @param <K>           The cache key type
     * @param <V>           The bean type
     * @return The resolved bean
     * @throws SerdeException If bean creation or initialization fails
     */
    public <K, V extends BeanNode> V resolveBean(Map<K, Claim<V>> inProgressMap,
                                                 Map<K, V> publishedMap,
                                                 K key,
                                                 BeanCreator<V> creator,
                                                 BeanInitializer<V> initializer,
                                                 boolean initialize) throws SerdeException {
        while (true) {
            Wave existingWave = CURRENT_WAVE.get();
            boolean outermost = existingWave == null;
            try {
                return resolveOnce(inProgressMap, publishedMap, key, creator, initializer, initialize, existingWave, outermost);
            } catch (WaveRestartSignal signal) {
                if (!outermost) {
                    throw signal;
                }
                awaitWaveWithoutOwnership(signal.blockingWave, signal.stillBlocked);
            }
        }
    }

    /**
     * Initializes a standalone bean instance outside a registry map (for example, direct calls to
     * {@code initialize(ReentrantLock, ...)}), coordinating safely with any active wave.
     *
     * @param bean        The bean to initialize
     * @param initializer Runs the bean's initialization within the active wave
     * @param <V>         The bean type
     * @throws SerdeException If initialization fails
     */
    public <V extends BeanNode> void initializeStandalone(V bean, BeanInitializer<V> initializer) throws SerdeException {
        if (bean.isPublished()) {
            return;
        }
        while (true) {
            Wave existingWave = CURRENT_WAVE.get();
            boolean outermost = existingWave == null;
            try {
                initializeStandaloneOnce(bean, initializer, existingWave, outermost);
                return;
            } catch (WaveRestartSignal signal) {
                if (!outermost) {
                    throw signal;
                }
                awaitWaveWithoutOwnership(signal.blockingWave, signal.stillBlocked);
            }
        }
    }

    private <K, V extends BeanNode> V resolveOnce(Map<K, Claim<V>> inProgressMap,
                                                  Map<K, V> publishedMap,
                                                  K key,
                                                  BeanCreator<V> creator,
                                                  BeanInitializer<V> initializer,
                                                  boolean initialize,
                                                  @Nullable Wave existingWave,
                                                  boolean outermost) throws SerdeException {
        Wave wave;
        Claim<V> claim;
        MapPendingEntry<K, V> createdEntry = null;
        boolean createdClaim = false;
        int myScopeDepth;
        int parentLowScope;
        int pendingMark;
        int completedMark;
        int dependencyMark;
        int inheritedMark;

        stateLock.lock();
        try {
            while (true) {
                V published = publishedMap.get(key);
                if (published != null) {
                    return published;
                }
                Claim<V> existingClaim = inProgressMap.get(key);
                if (existingClaim != null) {
                    if (existingClaim.wave == existingWave) {
                        wave = existingWave;
                        claim = existingClaim;
                        break;
                    }
                    awaitWave(existingWave, existingClaim.wave, () -> !existingClaim.released);
                    continue;
                }
                wave = existingWave != null ? existingWave : new Wave();
                if (outermost) {
                    CURRENT_WAVE.set(wave);
                }
                claim = new Claim<>(wave, wave.scopeDepth + 1);
                inProgressMap.put(key, claim);
                createdClaim = true;
                break;
            }
            wave.scopeDepth++;
            myScopeDepth = wave.scopeDepth;
            parentLowScope = wave.currentLowScope;
            pendingMark = wave.pendingEntries.size();
            completedMark = wave.completed.size();
            dependencyMark = wave.dependencyEdges.size();
            inheritedMark = wave.inheritedDocumentBounds.size();
            if (createdClaim) {
                createdEntry = new MapPendingEntry<>(inProgressMap, publishedMap, key, claim);
                wave.pendingEntries.add(createdEntry);
                wave.currentLowScope = myScopeDepth;
            } else if (initialize && claim.bean != null && adoptUninitializedClaim(wave, claim.bean, myScopeDepth)) {
                wave.currentLowScope = myScopeDepth;
            } else {
                wave.currentLowScope = Math.min(myScopeDepth, claim.ownerScopeDepth);
            }
        } finally {
            stateLock.unlock();
        }

        boolean succeeded = false;
        try {
            V bean = claim.bean;
            if (bean == null) {
                V created = creator.create();
                stateLock.lock();
                try {
                    if (claim.bean == null) {
                        claim.bean = created;
                        created.setOwnerWave(wave);
                        wave.recordBeanScopeDepth(created, claim.ownerScopeDepth);
                        if (createdEntry != null) {
                            wave.pendingEntryByBean.put(created, createdEntry);
                        }
                    }
                    bean = claim.bean;
                } finally {
                    stateLock.unlock();
                }
            }
            if (initialize) {
                initializer.initialize(bean, wave);
            }
            succeeded = true;
            return bean;
        } finally {
            finishScope(wave, outermost, succeeded, myScopeDepth, parentLowScope, pendingMark, completedMark, dependencyMark, inheritedMark);
        }
    }

    private <V extends BeanNode> void initializeStandaloneOnce(V bean,
                                                               BeanInitializer<V> initializer,
                                                               @Nullable Wave existingWave,
                                                               boolean outermost) throws SerdeException {
        Wave wave;
        boolean claimedBean = false;
        int myScopeDepth;
        int parentLowScope;
        int pendingMark;
        int completedMark;
        int dependencyMark;
        int inheritedMark;

        stateLock.lock();
        try {
            while (true) {
                if (bean.isPublished()) {
                    return;
                }
                Wave owner = bean.ownerWave();
                if (owner != null) {
                    if (owner == existingWave) {
                        wave = existingWave;
                        break;
                    }
                    awaitWave(existingWave, owner, () -> bean.ownerWave() == owner);
                    continue;
                }
                wave = existingWave != null ? existingWave : new Wave();
                if (outermost) {
                    CURRENT_WAVE.set(wave);
                }
                bean.setOwnerWave(wave);
                claimedBean = true;
                break;
            }
            wave.scopeDepth++;
            myScopeDepth = wave.scopeDepth;
            parentLowScope = wave.currentLowScope;
            pendingMark = wave.pendingEntries.size();
            completedMark = wave.completed.size();
            dependencyMark = wave.dependencyEdges.size();
            inheritedMark = wave.inheritedDocumentBounds.size();
            if (claimedBean) {
                StandalonePendingEntry standaloneEntry = new StandalonePendingEntry(bean);
                wave.recordBeanScopeDepth(bean, myScopeDepth);
                wave.pendingEntryByBean.put(bean, standaloneEntry);
                wave.pendingEntries.add(standaloneEntry);
                wave.currentLowScope = myScopeDepth;
            } else if (adoptUninitializedClaim(wave, bean, myScopeDepth)) {
                wave.currentLowScope = myScopeDepth;
            } else {
                wave.currentLowScope = Math.min(myScopeDepth, wave.beanScopeDepth(bean));
            }
        } finally {
            stateLock.unlock();
        }

        boolean succeeded = false;
        try {
            initializer.initialize(bean, wave);
            succeeded = true;
        } finally {
            finishScope(wave, outermost, succeeded, myScopeDepth, parentLowScope, pendingMark, completedMark, dependencyMark, inheritedMark);
        }
    }

    private static boolean adoptUninitializedClaim(Wave wave, BeanNode bean, int myScopeDepth) {
        if (bean.isInitializing() || bean.isLocalInitialized() || bean.isPublished()) {
            return false;
        }
        PendingEntry original = wave.pendingEntryByBean.get(bean);
        if (original == null || original.isReleased()) {
            return false;
        }
        int previousScope = wave.beanScopeDepth(bean);
        original.setScopeDepth(myScopeDepth);
        wave.recordBeanScopeDepth(bean, myScopeDepth);
        wave.pendingEntries.add(new AdoptedPendingEntry(wave, original, previousScope));
        return true;
    }

    private void awaitWave(@Nullable Wave waitingWave, Wave blockingWave, BooleanSupplier stillBlocked) {
        if (waitingWave != null && wouldDeadlock(waitingWave, blockingWave)) {
            throw new WaveRestartSignal(blockingWave, stillBlocked);
        }
        if (waitingWave != null) {
            waitingWave.waitingOn = blockingWave;
        }
        try {
            while (!blockingWave.finished && stillBlocked.getAsBoolean()) {
                stateChanged.awaitUninterruptibly();
            }
        } finally {
            if (waitingWave != null) {
                waitingWave.waitingOn = null;
            }
        }
    }

    private void awaitWaveWithoutOwnership(Wave blockingWave, BooleanSupplier stillBlocked) {
        stateLock.lock();
        try {
            while (!blockingWave.finished && stillBlocked.getAsBoolean()) {
                stateChanged.awaitUninterruptibly();
            }
        } finally {
            stateLock.unlock();
        }
    }

    private static boolean wouldDeadlock(Wave waitingWave, Wave blockingWave) {
        for (Wave cursor = blockingWave; cursor != null; cursor = cursor.waitingOn) {
            if (cursor == waitingWave) {
                return true;
            }
        }
        return false;
    }

    private void finishScope(Wave wave,
                             boolean outermost,
                             boolean succeeded,
                             int myScopeDepth,
                             int parentLowScope,
                             int pendingMark,
                             int completedMark,
                             int dependencyMark,
                             int inheritedMark) {
        stateLock.lock();
        try {
            wave.scopeDepth--;
            boolean releasedAny = false;
            if (!succeeded) {
                releasedAny = rollbackTo(wave, pendingMark, completedMark, dependencyMark, inheritedMark);
                wave.currentLowScope = parentLowScope;
            } else if (outermost) {
                publishSubtree(wave, 0, 0, 0, 0);
                wave.inheritedDocumentBounds.clear();
                wave.currentLowScope = parentLowScope;
            } else if (canPublishSubtree(wave, myScopeDepth, pendingMark, completedMark)) {
                publishSubtree(wave, pendingMark, completedMark, dependencyMark, inheritedMark);
                releasedAny = true;
                wave.currentLowScope = parentLowScope;
            } else {
                int pendingSize = wave.pendingEntries.size();
                int completedSize = wave.completed.size();
                if (pendingSize > pendingMark || completedSize > completedMark) {
                    int handoffScope = Math.min(wave.currentLowScope, myScopeDepth - 1);
                    for (int i = pendingMark; i < pendingSize; i++) {
                        PendingEntry entry = wave.pendingEntries.get(i);
                        if (!entry.isReleased()) {
                            entry.demoteScopeDepth(handoffScope);
                            BeanNode entryBean = entry.bean();
                            if (entryBean != null) {
                                wave.demoteBeanScopeDepth(entryBean, handoffScope);
                            }
                        }
                    }
                    for (int i = completedMark; i < completedSize; i++) {
                        wave.recordUnresolvedScopeDepth(wave.completed.get(i), handoffScope);
                    }
                    wave.currentLowScope = Math.min(parentLowScope, handoffScope);
                } else {
                    wave.currentLowScope = Math.min(parentLowScope, wave.currentLowScope);
                }
            }
            if (outermost) {
                wave.finished = true;
                CURRENT_WAVE.remove();
                stateChanged.signalAll();
            } else if (releasedAny) {
                stateChanged.signalAll();
            }
        } finally {
            stateLock.unlock();
        }
    }

    private static boolean canPublishSubtree(Wave wave,
                                             int myScopeDepth,
                                             int pendingMark,
                                             int completedMark) {
        if (wave.currentLowScope < myScopeDepth) {
            return false;
        }
        int pendingSize = wave.pendingEntries.size();
        int completedSize = wave.completed.size();
        boolean hasWork = completedSize > completedMark;
        for (int i = pendingMark; i < pendingSize; i++) {
            PendingEntry entry = wave.pendingEntries.get(i);
            if (!entry.isReleased()) {
                if (!entry.isReadyToPublish()) {
                    return false;
                }
                hasWork = true;
            }
        }
        if (!hasWork) {
            return false;
        }
        for (int i = completedMark; i < completedSize; i++) {
            if (wave.beanScopeDepth(wave.completed.get(i)) < myScopeDepth) {
                return false;
            }
        }
        return true;
    }

    private static void publishSubtree(Wave wave,
                                       int pendingMark,
                                       int completedMark,
                                       int dependencyMark,
                                       int inheritedMark) {
        int completedSize = wave.completed.size();
        if (completedSize > completedMark) {
            IdentityHashMap<BeanNode, Boolean> publishingBeans = new IdentityHashMap<>(completedSize - completedMark);
            ArrayDeque<BeanNode> boundQueue = new ArrayDeque<>();
            for (int i = completedMark; i < completedSize; i++) {
                BeanNode bean = wave.completed.get(i);
                publishingBeans.put(bean, Boolean.TRUE);
                if (bean.isDocumentBound()) {
                    boundQueue.addLast(bean);
                }
            }
            int inheritedSize = wave.inheritedDocumentBounds.size();
            if (inheritedSize > inheritedMark) {
                int writeIndex = inheritedMark;
                for (int i = inheritedMark; i < inheritedSize; i++) {
                    BeanNode inherited = wave.inheritedDocumentBounds.get(i);
                    if (publishingBeans.containsKey(inherited)) {
                        if (inherited.ownerWave() == wave && !inherited.isDocumentBound()) {
                            inherited.markDocumentBound();
                            boundQueue.addLast(inherited);
                        }
                    } else {
                        wave.inheritedDocumentBounds.set(writeIndex++, inherited);
                    }
                }
                wave.inheritedDocumentBounds.subList(writeIndex, inheritedSize).clear();
            }
            int dependencySize = wave.dependencyEdges.size();
            if (!boundQueue.isEmpty() && dependencySize > dependencyMark) {
                IdentityHashMap<BeanNode, List<BeanNode>> dependentsBySource = new IdentityHashMap<>();
                for (int i = dependencyMark; i < dependencySize; i++) {
                    DependencyEdge edge = wave.dependencyEdges.get(i);
                    if (publishingBeans.containsKey(edge.source())) {
                        dependentsBySource.computeIfAbsent(edge.source(), ignored -> new ArrayList<>()).add(edge.dependent());
                    }
                }
                while (!boundQueue.isEmpty()) {
                    BeanNode boundBean = boundQueue.removeFirst();
                    List<BeanNode> dependents = dependentsBySource.remove(boundBean);
                    if (dependents != null) {
                        for (BeanNode dependent : dependents) {
                            if (dependent.ownerWave() == wave) {
                                if (publishingBeans.containsKey(dependent)) {
                                    if (!dependent.isDocumentBound()) {
                                        dependent.markDocumentBound();
                                        boundQueue.addLast(dependent);
                                    }
                                } else {
                                    wave.inheritedDocumentBounds.add(dependent);
                                }
                            }
                        }
                    }
                }
            }
            for (int i = completedMark; i < completedSize; i++) {
                BeanNode bean = wave.completed.get(i);
                bean.setOwnerWave(null);
                bean.markPublished();
                wave.clearBeanState(bean);
            }
            wave.completed.subList(completedMark, completedSize).clear();
        }
        int dependencySize = wave.dependencyEdges.size();
        if (dependencySize > dependencyMark) {
            wave.dependencyEdges.subList(dependencyMark, dependencySize).clear();
        }
        int pendingSize = wave.pendingEntries.size();
        if (pendingSize > pendingMark) {
            for (int i = pendingMark; i < pendingSize; i++) {
                PendingEntry entry = wave.pendingEntries.get(i);
                if (!entry.isReleased()) {
                    entry.publishIfReady();
                    BeanNode entryBean = entry.bean();
                    if (entryBean != null) {
                        wave.clearBeanState(entryBean);
                    }
                }
            }
            wave.pendingEntries.subList(pendingMark, pendingSize).clear();
        }
    }

    private static boolean rollbackTo(Wave wave,
                                      int pendingMark,
                                      int completedMark,
                                      int dependencyMark,
                                      int inheritedMark) {
        int inheritedSize = wave.inheritedDocumentBounds.size();
        if (inheritedSize > inheritedMark) {
            wave.inheritedDocumentBounds.subList(inheritedMark, inheritedSize).clear();
        }
        int dependencySize = wave.dependencyEdges.size();
        if (dependencySize > dependencyMark) {
            wave.dependencyEdges.subList(dependencyMark, dependencySize).clear();
        }
        int completedSize = wave.completed.size();
        for (int i = completedMark; i < completedSize; i++) {
            BeanNode bean = wave.completed.get(i);
            bean.rollbackLocalInit();
            wave.unresolvedScopeDepths.remove(bean);
        }
        if (completedSize > completedMark) {
            wave.completed.subList(completedMark, completedSize).clear();
        }
        boolean releasedAny = false;
        int pendingSize = wave.pendingEntries.size();
        for (int i = pendingMark; i < pendingSize; i++) {
            PendingEntry entry = wave.pendingEntries.get(i);
            if (entry.evict()) {
                releasedAny = true;
                BeanNode entryBean = entry.bean();
                if (entryBean != null) {
                    wave.clearBeanState(entryBean);
                }
            }
        }
        if (pendingSize > pendingMark) {
            wave.pendingEntries.subList(pendingMark, pendingSize).clear();
        }
        return releasedAny;
    }

    /**
     * Per-thread initialization wave tracking active beans, locally completed beans, dependency edges,
     * and pending cache claims.
     */
    public static final class Wave {
        private int scopeDepth;
        private int currentLowScope = Integer.MAX_VALUE;
        private final ArrayDeque<BeanNode> active = new ArrayDeque<>();
        private final List<BeanNode> completed = new ArrayList<>();
        private final List<DependencyEdge> dependencyEdges = new ArrayList<>();
        private final List<BeanNode> inheritedDocumentBounds = new ArrayList<>();
        private final List<PendingEntry> pendingEntries = new ArrayList<>();
        private final IdentityHashMap<BeanNode, PendingEntry> pendingEntryByBean = new IdentityHashMap<>();
        private final IdentityHashMap<BeanNode, Integer> beanScopeDepths = new IdentityHashMap<>();
        private final IdentityHashMap<BeanNode, Integer> unresolvedScopeDepths = new IdentityHashMap<>();
        @Nullable
        private Wave waitingOn;
        private boolean finished;

        private Wave() {
        }

        private void recordBeanScopeDepth(BeanNode bean, int depth) {
            beanScopeDepths.put(bean, depth);
        }

        private void demoteBeanScopeDepth(BeanNode bean, int depth) {
            Integer existing = beanScopeDepths.get(bean);
            if (existing == null || depth < existing) {
                beanScopeDepths.put(bean, depth);
            }
        }

        private int beanScopeDepth(BeanNode bean) {
            Integer depth = beanScopeDepths.get(bean);
            return depth != null ? depth : 1;
        }

        private void recordUnresolvedScopeDepth(BeanNode bean, int depth) {
            Integer existing = unresolvedScopeDepths.get(bean);
            if (existing == null || depth < existing) {
                unresolvedScopeDepths.put(bean, depth);
            }
        }

        private int unresolvedScopeDepth(BeanNode bean) {
            Integer depth = unresolvedScopeDepths.get(bean);
            return depth != null ? depth : beanScopeDepth(bean);
        }

        private void clearBeanState(BeanNode bean) {
            pendingEntryByBean.remove(bean);
            beanScopeDepths.remove(bean);
            unresolvedScopeDepths.remove(bean);
        }

        /**
         * Records that a bean has started running its property initialization on this wave's owning thread.
         *
         * @param bean The bean
         */
        public void enterBean(BeanNode bean) {
            active.addLast(bean);
        }

        /**
         * Records that the innermost bean finished running its property initialization.
         *
         * @param bean      The bean
         * @param succeeded Whether the bean completed its local initialization normally
         */
        public void exitBean(BeanNode bean, boolean succeeded) {
            BeanNode popped = active.removeLast();
            if (popped != bean) {
                throw new IllegalStateException("Mismatched bean initialization exit");
            }
            if (succeeded) {
                completed.add(bean);
            }
        }

        /**
         * Records that every bean currently initializing beneath {@code source} depends on {@code source}'s
         * final document-bound state once the enclosing cycle completes.
         *
         * @param source A bean still being initialized, reached again through a cycle
         */
        public void recordCycleDependents(BeanNode source) {
            int startIndex = dependencyEdges.size();
            for (Iterator<BeanNode> iterator = active.descendingIterator(); iterator.hasNext(); ) {
                BeanNode dependent = iterator.next();
                if (dependent == source) {
                    int sourceScope = beanScopeDepth(source);
                    if (sourceScope < currentLowScope) {
                        currentLowScope = sourceScope;
                    }
                    return;
                }
                dependencyEdges.add(new DependencyEdge(source, dependent));
            }
            if (dependencyEdges.size() > startIndex) {
                dependencyEdges.subList(startIndex, dependencyEdges.size()).clear();
            }
        }

        /**
         * Records that every bean currently active on this wave's initialization stack depends on {@code source}'s
         * final document-bound state once the enclosing cycle completes.
         *
         * @param source A bean already locally initialized in this wave
         */
        public void recordActiveDependents(BeanNode source) {
            for (BeanNode dependent : active) {
                if (dependent != source) {
                    dependencyEdges.add(new DependencyEdge(source, dependent));
                }
            }
            int sourceScope = unresolvedScopeDepth(source);
            if (sourceScope < currentLowScope) {
                currentLowScope = sourceScope;
            }
        }
    }

    /**
     * An in-progress cache claim owned by a specific {@link Wave}.
     *
     * @param <V> The bean type
     */
    public static final class Claim<V extends BeanNode> {
        private final Wave wave;
        private int ownerScopeDepth;
        @Nullable
        private V bean;
        private boolean released;

        private Claim(Wave wave, int ownerScopeDepth) {
            this.wave = wave;
            this.ownerScopeDepth = ownerScopeDepth;
        }
    }

    /**
     * Factory for constructing a new bean instance outside the coordinator's state lock.
     *
     * @param <V> The bean type
     */
    @FunctionalInterface
    public interface BeanCreator<V extends BeanNode> {
        /**
         * Creates a new bean instance.
         *
         * @return The created bean
         * @throws SerdeException If creation fails
         */
        V create() throws SerdeException;
    }

    /**
     * Callback for initializing a bean within a wave outside the coordinator's state lock.
     *
     * @param <V> The bean type
     */
    @FunctionalInterface
    public interface BeanInitializer<V extends BeanNode> {
        /**
         * Initializes the bean within the given wave.
         *
         * @param bean The bean
         * @param wave The active wave
         * @throws SerdeException If initialization fails
         */
        void initialize(V bean, Wave wave) throws SerdeException;
    }

    /**
     * Participant in a coordinated bean initialization wave.
     */
    public interface BeanNode {

        /**
         * Returns whether this bean has been published as fully initialized.
         *
         * @return {@code true} once published
         */
        boolean isPublished();

        /**
         * Returns whether this bean is currently running its property initialization.
         *
         * @return {@code true} while initializing
         */
        boolean isInitializing();

        /**
         * Returns whether this bean has finished local initialization within its owning wave.
         *
         * @return {@code true} once local initialization completes
         */
        boolean isLocalInitialized();

        /**
         * Returns the wave currently owning this bean, or {@code null} when unowned or published.
         *
         * @return The owning wave, or {@code null}
         */
        @Nullable
        Wave ownerWave();

        /**
         * Sets the wave currently owning this bean (called under the coordinator's state lock).
         *
         * @param wave The owning wave, or {@code null}
         */
        void setOwnerWave(@Nullable Wave wave);

        /**
         * Returns whether this bean is bound to the document context.
         *
         * @return {@code true} if document-bound
         */
        boolean isDocumentBound();

        /**
         * Marks this bean as document-bound before wave publication.
         */
        void markDocumentBound();

        /**
         * Finalizes this bean and publishes it as initialized.
         */
        void markPublished();

        /**
         * Resets local initialization state after a failed subtree rollback.
         */
        void rollbackLocalInit();
    }

    private record DependencyEdge(BeanNode source, BeanNode dependent) {
    }

    private interface PendingEntry {
        @Nullable
        BeanNode bean();

        boolean isReleased();

        boolean isReadyToPublish();

        void setScopeDepth(int scopeDepth);

        void demoteScopeDepth(int scopeDepth);

        void publishIfReady();

        boolean evict();
    }

    private record MapPendingEntry<K, V extends BeanNode>(
        Map<K, Claim<V>> inProgressMap,
        Map<K, V> publishedMap,
        K key,
        Claim<V> claim
    ) implements PendingEntry {
        @Override
        @Nullable
        public BeanNode bean() {
            return claim.bean;
        }

        @Override
        public boolean isReleased() {
            return claim.released;
        }

        @Override
        public boolean isReadyToPublish() {
            if (claim.released) {
                return true;
            }
            V bean = claim.bean;
            return bean != null && bean.isLocalInitialized();
        }

        @Override
        public void setScopeDepth(int scopeDepth) {
            claim.ownerScopeDepth = scopeDepth;
        }

        @Override
        public void demoteScopeDepth(int scopeDepth) {
            if (scopeDepth < claim.ownerScopeDepth) {
                claim.ownerScopeDepth = scopeDepth;
            }
        }

        @Override
        public void publishIfReady() {
            if (claim.released) {
                return;
            }
            inProgressMap.remove(key, claim);
            claim.released = true;
            V bean = claim.bean;
            if (bean != null) {
                bean.setOwnerWave(null);
                if (bean.isPublished()) {
                    publishedMap.put(key, bean);
                }
            }
        }

        @Override
        public boolean evict() {
            if (claim.released) {
                return false;
            }
            inProgressMap.remove(key, claim);
            claim.released = true;
            V bean = claim.bean;
            if (bean != null) {
                bean.setOwnerWave(null);
                bean.rollbackLocalInit();
            }
            return true;
        }
    }

    private static final class StandalonePendingEntry implements PendingEntry {
        private final BeanNode bean;
        private boolean released;

        private StandalonePendingEntry(BeanNode bean) {
            this.bean = bean;
        }

        @Override
        public BeanNode bean() {
            return bean;
        }

        @Override
        public boolean isReleased() {
            return released;
        }

        @Override
        public boolean isReadyToPublish() {
            return released || bean.isLocalInitialized();
        }

        @Override
        public void setScopeDepth(int scopeDepth) {
        }

        @Override
        public void demoteScopeDepth(int scopeDepth) {
        }

        @Override
        public void publishIfReady() {
            if (released) {
                return;
            }
            released = true;
            bean.setOwnerWave(null);
        }

        @Override
        public boolean evict() {
            if (released) {
                return false;
            }
            released = true;
            bean.setOwnerWave(null);
            bean.rollbackLocalInit();
            return true;
        }
    }

    private record AdoptedPendingEntry(Wave wave, PendingEntry delegate, int previousScopeDepth) implements PendingEntry {
        @Override
        @Nullable
        public BeanNode bean() {
            return delegate.bean();
        }

        @Override
        public boolean isReleased() {
            return delegate.isReleased();
        }

        @Override
        public boolean isReadyToPublish() {
            return delegate.isReadyToPublish();
        }

        @Override
        public void setScopeDepth(int scopeDepth) {
            delegate.setScopeDepth(scopeDepth);
        }

        @Override
        public void demoteScopeDepth(int scopeDepth) {
            delegate.demoteScopeDepth(scopeDepth);
        }

        @Override
        public void publishIfReady() {
            delegate.publishIfReady();
        }

        @Override
        public boolean evict() {
            if (!delegate.isReleased()) {
                delegate.setScopeDepth(previousScopeDepth);
                BeanNode bean = delegate.bean();
                if (bean != null) {
                    wave.recordBeanScopeDepth(bean, previousScopeDepth);
                    wave.unresolvedScopeDepths.remove(bean);
                    bean.rollbackLocalInit();
                }
            }
            return false;
        }
    }

    private static final class WaveRestartSignal extends Error {
        private static final long serialVersionUID = 1L;
        private final transient Wave blockingWave;
        private final transient BooleanSupplier stillBlocked;

        private WaveRestartSignal(Wave blockingWave, BooleanSupplier stillBlocked) {
            super(null, null, false, false);
            this.blockingWave = blockingWave;
            this.stillBlocked = stillBlocked;
        }
    }
}
