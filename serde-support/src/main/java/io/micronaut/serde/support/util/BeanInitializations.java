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
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentMap;

/**
 * Coordinates thread-private initialization waves for {@code DeserBean} and {@code SerBean} graphs.
 * <p>
 * On a cache miss, a thread constructs and initializes the reachable bean graph inside a thread-local
 * wave without exposing unfinished beans to other threads and without holding locks across nested
 * serde lookups. Once the outermost initialization scope finishes, document-binding flags propagate
 * across all recorded usage edges, each bean completes publication cleanup, and initialized entries
 * are published into their registry maps with {@link ConcurrentMap#putIfAbsent(Object, Object)}.
 *
 * @since 3.3.0
 */
@Internal
public final class BeanInitializations {

    private static final ThreadLocal<@Nullable BeanInitializations> CURRENT = new ThreadLocal<>();

    private final List<Pending<?, ?>> pending = new ArrayList<>();
    private final Map<PendingKey, Bean> pendingIndex = new HashMap<>();
    private final ArrayDeque<Bean> initializing = new ArrayDeque<>();
    private final List<Bean> ready = new ArrayList<>();
    private final List<UseEdge> uses = new ArrayList<>();
    private int depth;

    private BeanInitializations() {
    }

    /**
     * Returns whether the current thread is inside an active bean-initialization wave.
     *
     * @return {@code true} while the current thread is initializing a bean graph
     */
    public static boolean isActive() {
        return CURRENT.get() != null;
    }

    /**
     * Finds a published bean or creates one inside the current thread's initialization wave,
     * initializing it when {@code init} is non-null.
     *
     * @param published The published registry map
     * @param key       The cache key
     * @param creator   The bean constructor
     * @param init      The bean initializer, or {@code null} to construct without initializing yet
     * @param <K>       The key type
     * @param <B>       The bean type
     * @return The published bean on a cache hit or outermost publication, or the wave-local bean while nested
     * @throws SerdeException If bean construction or initialization fails
     */
    public static <K, B extends Bean> B find(ConcurrentMap<K, B> published,
                                             K key,
                                             Creator<B> creator,
                                             @Nullable Initializer<B> init) throws SerdeException {
        B existing = published.get(key);
        if (existing != null) {
            if (existing.documentBound) {
                recordPublishedUse(existing);
            }
            return existing;
        }
        BeanInitializations wave = current();
        int pendingMark = wave.pending.size();
        int readyMark = wave.ready.size();
        int usesMark = wave.uses.size();
        PendingKey pendingKey = new PendingKey(published, key);
        wave.depth++;
        boolean completed = false;
        boolean publishedWave = false;
        B bean;
        try {
            @SuppressWarnings("unchecked")
            B pendingBean = (B) wave.pendingIndex.get(pendingKey);
            bean = pendingBean;
            if (bean == null) {
                bean = creator.create();
                wave.addPending(pendingKey, published, key, bean);
            }
            if (init != null) {
                wave.initializeBean(bean, init);
            }
            completed = true;
        } finally {
            publishedWave = wave.exit(completed, pendingMark, readyMark, usesMark);
        }
        if (publishedWave) {
            B winner = published.get(key);
            if (winner != null) {
                return winner;
            }
        }
        return bean;
    }

    /**
     * Initializes a bean already created within the current wave (such as a subtype or unwrapped child)
     * or a standalone bean initialized outside a registry map.
     *
     * @param bean The bean to initialize
     * @param init The bean initializer
     * @param <B>  The bean type
     * @throws SerdeException If initialization fails
     */
    public static <B extends Bean> void initialize(B bean, Initializer<B> init) throws SerdeException {
        if (bean.initialized) {
            if (bean.documentBound) {
                recordPublishedUse(bean);
            }
            return;
        }
        BeanInitializations wave = current();
        int pendingMark = wave.pending.size();
        int readyMark = wave.ready.size();
        int usesMark = wave.uses.size();
        wave.depth++;
        boolean completed = false;
        try {
            wave.initializeBean(bean, init);
            completed = true;
        } finally {
            wave.exit(completed, pendingMark, readyMark, usesMark);
        }
    }

    private static BeanInitializations current() {
        BeanInitializations wave = CURRENT.get();
        if (wave == null) {
            wave = new BeanInitializations();
            CURRENT.set(wave);
        }
        return wave;
    }

    @SuppressWarnings("ReferenceEquality")
    private static void recordPublishedUse(Bean bean) {
        BeanInitializations wave = CURRENT.get();
        if (wave != null) {
            Bean user = wave.initializing.peekLast();
            if (user != null && user != bean) {
                wave.uses.add(new UseEdge(bean, user));
            }
        }
    }

    private <K, B extends Bean> void addPending(PendingKey pendingKey, ConcurrentMap<K, B> published, K key, B bean) {
        pending.add(new Pending<>(pendingKey, published, key, bean));
        pendingIndex.put(pendingKey, bean);
    }

    @SuppressWarnings("ReferenceEquality")
    private <B extends Bean> void initializeBean(B bean, Initializer<B> init) throws SerdeException {
        Bean user = initializing.peekLast();
        if (user != null && user != bean) {
            uses.add(new UseEdge(bean, user));
        }
        if (bean.initialized || bean.ready || bean.initializing) {
            return;
        }
        bean.initializing = true;
        initializing.addLast(bean);
        boolean succeeded = false;
        try {
            init.initialize(bean);
            bean.ready = true;
            ready.add(bean);
            succeeded = true;
        } finally {
            initializing.removeLast();
            bean.initializing = false;
            if (!succeeded) {
                bean.onRollback();
            }
        }
    }

    private boolean exit(boolean completed, int pendingMark, int readyMark, int usesMark) {
        depth--;
        if (!completed) {
            rollback(pendingMark, readyMark, usesMark);
            if (depth == 0) {
                CURRENT.remove();
            }
            return false;
        }
        if (depth == 0) {
            try {
                publish();
            } finally {
                CURRENT.remove();
            }
            return true;
        }
        return false;
    }

    private void rollback(int pendingMark, int readyMark, int usesMark) {
        for (int i = readyMark; i < ready.size(); i++) {
            Bean bean = ready.get(i);
            bean.ready = false;
            bean.onRollback();
        }
        ready.subList(readyMark, ready.size()).clear();
        for (int i = pendingMark; i < pending.size(); i++) {
            pendingIndex.remove(pending.get(i).indexKey);
        }
        pending.subList(pendingMark, pending.size()).clear();
        uses.subList(usesMark, uses.size()).clear();
    }

    private void publish() {
        propagateDocumentBinding();
        for (int i = 0; i < ready.size(); i++) {
            Bean bean = ready.get(i);
            bean.onPublish();
            bean.initialized = true;
        }
        for (int i = 0; i < pending.size(); i++) {
            Pending<?, ?> entry = pending.get(i);
            if (entry.bean.initialized) {
                entry.publish();
            }
        }
    }

    private void propagateDocumentBinding() {
        boolean changed;
        do {
            changed = false;
            for (int i = 0; i < uses.size(); i++) {
                UseEdge edge = uses.get(i);
                if (edge.used.documentBound && !edge.user.documentBound) {
                    edge.user.documentBound = true;
                    changed = true;
                }
            }
        } while (changed);
    }

    /**
     * Base lifecycle state for beans initialized by {@link BeanInitializations}.
     */
    public abstract static class Bean {
        volatile boolean initialized;
        boolean initializing;
        boolean ready;
        volatile boolean documentBound;

        /**
         * Returns whether this bean's initialization wave has completed publication.
         *
         * @return {@code true} once this bean's initialization wave has published
         */
        public final boolean isInitialized() {
            return initialized;
        }

        /**
         * Returns whether initializing this bean or one of its dependencies bound it to a document context.
         *
         * @return {@code true} when this bean is document-bound
         */
        public final boolean isDocumentBound() {
            return documentBound;
        }

        /**
         * Updates whether this bean is bound to a document context.
         *
         * @param documentBound Whether the bean is document-bound
         */
        protected final void setDocumentBound(boolean documentBound) {
            this.documentBound = documentBound;
        }

        /**
         * Runs once the enclosing initialization wave completes and has propagated document binding,
         * immediately before the bean is marked initialized and published.
         */
        protected void onPublish() {
        }

        /**
         * Resets initialization-time state if the enclosing initialization scope rolls back after a failure.
         */
        protected void onRollback() {
            this.documentBound = false;
        }
    }

    /**
     * Creates a new bean instance during a wave cache miss.
     *
     * @param <B> The bean type
     */
    @FunctionalInterface
    public interface Creator<B extends Bean> {

        /**
         * Constructs the bean instance.
         *
         * @return The newly constructed bean
         * @throws SerdeException If construction fails
         */
        B create() throws SerdeException;
    }

    /**
     * Initializes a bean instance inside an active wave.
     *
     * @param <B> The bean type
     */
    @FunctionalInterface
    public interface Initializer<B extends Bean> {

        /**
         * Initializes the supplied bean.
         *
         * @param bean The bean to initialize
         * @throws SerdeException If initialization fails
         */
        void initialize(B bean) throws SerdeException;
    }

    private static final class PendingKey {
        private final ConcurrentMap<?, ?> published;
        private final Object key;
        private final int hash;

        private PendingKey(ConcurrentMap<?, ?> published, Object key) {
            this.published = published;
            this.key = key;
            this.hash = 31 * System.identityHashCode(published) + key.hashCode();
        }

        @Override
        public int hashCode() {
            return hash;
        }

        @Override
        @SuppressWarnings("ReferenceEquality")
        public boolean equals(@Nullable Object obj) {
            if (this == obj) {
                return true;
            }
            if (!(obj instanceof PendingKey other)) {
                return false;
            }
            return published == other.published && key.equals(other.key);
        }
    }

    private record Pending<K, B extends Bean>(PendingKey indexKey, ConcurrentMap<K, B> published, K key, B bean) {
        void publish() {
            published.putIfAbsent(key, bean);
        }
    }

    private record UseEdge(Bean used, Bean user) {
    }
}
