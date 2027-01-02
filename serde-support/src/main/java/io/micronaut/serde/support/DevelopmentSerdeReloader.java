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

import io.micronaut.context.ApplicationContextLifeCycle;
import io.micronaut.context.BeanContext;
import io.micronaut.context.BeanDependencyGraph;
import io.micronaut.context.BeanRegistration;
import io.micronaut.context.ConfigurableBeanContext;
import io.micronaut.context.DefaultBeanContext;
import io.micronaut.context.RuntimeBeanDefinition;
import io.micronaut.context.WatchableBeanContext;
import io.micronaut.context.annotation.Context;
import io.micronaut.context.env.DevelopmentActive;
import io.micronaut.context.processor.ExecutableMethodProcessor;
import io.micronaut.context.reload.ClassChange;
import io.micronaut.context.reload.ClassChangeEvent;
import io.micronaut.context.reload.ReloadStrategy;
import io.micronaut.core.annotation.Internal;
import io.micronaut.core.annotation.Creator;
import io.micronaut.core.beans.BeanIntrospection;
import io.micronaut.core.beans.BeanIntrospectionReference;
import io.micronaut.core.beans.BeanIntrospector;
import io.micronaut.core.beans.BeanMethod;
import io.micronaut.core.beans.BeanProperty;
import io.micronaut.core.beans.EnumBeanIntrospection;
import io.micronaut.core.reflect.ClassUtils;
import io.micronaut.inject.BeanDefinition;
import io.micronaut.inject.DelegatingBeanDefinition;
import io.micronaut.inject.qualifiers.AnyQualifier;
import io.micronaut.serde.Deserializer;
import io.micronaut.serde.SerdeRegistry;
import io.micronaut.serde.Serializer;
import io.micronaut.serde.config.annotation.SerdeConfig;
import io.micronaut.serde.support.deserializers.SerdeDeserializationPreInstantiateCallback;
import io.micronaut.serde.util.GeneratedSerdeEnumUtil;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Rebuilds the serde registry, and the object mappers made from it, when what they were built from
 * changes in development mode: a serializer or deserializer definition added or removed, or a reload
 * that changes an introspection or retires a classloader. A method body redefined in place, in a serializable
 * class or any other, changes none of that, except in an enum serialized by the value of a {@code @JsonValue}
 * method or property: its deserializer looks the constants up by the values they had when it was created.
 * It exists only in development mode, so nothing of it is on the
 * path of a serialization: the registry and the mappers are recreated as beans, and the next lookup
 * or injection gets the new ones.
 *
 * <p>The registry is recreated through {@link WatchableBeanContext#recreate(Object)}, which destroys the beans
 * that received it, the object mappers among them, as the dependency graph of a development context records,
 * so that they are created again on top of the new registry. A context that does not track bean dependencies
 * recreates nothing: the registry is kept, rather than replaced under beans that would keep the old one, and
 * the change is seen after a restart.</p>
 *
 * <p>A bean that received the registry, a mapper, or any of their dependents through a provider, such as a
 * {@code BeanProvider<JsonMapper>}, is not a dependent the graph destroys with them: the provider resolves the bean
 * on each call. Such a bean may still keep what it resolved, or a mapper it derived from it with
 * {@code cloneWithConfiguration}, {@code cloneWithViewClass} or {@code createSpecific}, which hold the registry they
 * were made from; the JSON media type codec of core keeps the mapper its provider gave it, for instance. The reloader
 * therefore recreates these beans too, after the registry, so that they derive their mappers again from the new one:
 * those of a registry that was replaced only, a singleton that owns a prototype holding one included, and each after
 * the holders it holds through a provider, so that it does not resolve one that a later recreation retires (see
 * {@link ProviderHolders}). A derived mapper is never changed or tracked: nothing of the serialization path, the clones included, knows of
 * development mode. A mapper derived by code that the graph does not see, such as a bean that looks the mapper up in
 * the context, follows only when that bean is recreated.</p>
 *
 * <p>Nothing is recreated if that would destroy the running application: stopping an embedded server stops the
 * context. The JSON media type codec is such a holder, since the codec registry and through it the server received
 * the codec. The context refuses such a recreation and counts the refusal, from which a development runtime learns
 * to restart the application, so that the change is applied anyway; the reloader recreates nothing more after a
 * refusal, since the restart builds everything again.</p>
 *
 * <p>It holds the context only, never the registry or a mapper: a bean that received the registry is
 * a dependent of it, which recreating the registry would destroy along with its watches.</p>
 *
 * @author graemerocher
 * @since 3.3.0
 */
@Internal
@Context
@DevelopmentActive
final class DevelopmentSerdeReloader {

    private static final Logger LOG = LoggerFactory.getLogger(DevelopmentSerdeReloader.class);
    private static final String INTROSPECTION_SUFFIX = "$Introspection";

    private final BeanContext beanContext;

    /**
     * @param beanContext The context, watched when it can be
     */
    DevelopmentSerdeReloader(BeanContext beanContext) {
        this.beanContext = beanContext;
        if (beanContext instanceof WatchableBeanContext watchable) {
            // the first batch is what the registry will be built from, or was, which the reconciliation below checks:
            // only what changes after it matters
            watchDefinitions(watchable, Serializer.class, "serializer definitions changed");
            watchDefinitions(watchable, Deserializer.class, "deserializer definitions changed");
            // the registry decides at creation whether generated deserializers stand down for the callback
            watchDefinitions(watchable, SerdeDeserializationPreInstantiateCallback.class, "deserialization pre-instantiate callback changed");
            watchable.classChanges().watch(this::onClassChange);
            reconcile();
        }
    }

    private void watchDefinitions(WatchableBeanContext watchable, Class<?> type, String reason) {
        watchable.definitions(type).watch(change -> {
            if (!change.initial()) {
                rebuild(reason);
            }
        });
    }

    private void onClassChange(ClassChangeEvent change) {
        if (change.strategy() != ReloadStrategy.RESTART) {
            invalidateEnumLookups(change);
        }
        if (affectsSerdes(change)) {
            rebuild("serializable classes changed");
        }
    }

    /**
     * Rebuilds a registry created before the definitions were watched, such as one an eager bean resolved, if a
     * definition registered in between, which the first batch of a watch carries rather than a change, is not one it
     * was built from.
     */
    private void reconcile() {
        for (BeanRegistration<SerdeRegistry> registration : beanContext.getActiveBeanRegistrations(SerdeRegistry.class)) {
            if (registration.bean() instanceof DefaultSerdeRegistry registry && !registry.isBuiltFromCurrentDefinitions()) {
                rebuild("a serde registry was built before definitions it misses");
                return;
            }
        }
    }

    /**
     * Forgets the serialized names that generated enum deserializers look values up by, for each enum that a reload
     * redefines in place, itself or its introspection: the class stays the same, so the lookup kept on it would
     * still hold the names it had before.
     *
     * @param change The class change
     */
    private static void invalidateEnumLookups(ClassChangeEvent change) {
        // the loader of the new generation sees the application's introspections, which the shared introspector, read
        // through the reloading thread's loader, may not
        BeanIntrospector introspector = BeanIntrospector.forClassLoader(change.newLoader());
        for (BeanIntrospection<Object> introspection : introspector.findIntrospections(
            reference -> isChanged(reference, change) && reference.isPresent())) {
            if (introspection instanceof EnumBeanIntrospection<?>) {
                GeneratedSerdeEnumUtil.invalidate(introspection.getBeanType());
            }
        }
    }

    /**
     * @param reference A reference to an introspection
     * @param change The class change
     * @return Whether the introspection, a generated class that is its own reference, wherever an import or a mixin
     * put it and however it named it, changed, or the type it is of did
     */
    private static boolean isChanged(BeanIntrospectionReference<?> reference, ClassChangeEvent change) {
        return change.affects(reference.getClass().getName()) || change.affects(reference.getName());
    }

    /**
     * Whether a class change concerns what the registry resolved. A change that restarts the application
     * creates a new registry with the new context. One applied in place does not: the registry caches by
     * class, so a change that retires a classloader leaves it holding classes and serdes of the retired
     * generation, and a changed introspection changes what a serde reads. A class redefined with its structure kept
     * changes neither: the serdes read it through generated classes that did not change, and call its new bodies.
     * An enum serialized by the value of a {@code @JsonValue} method or property is the exception: its serializer
     * calls the new body, but its deserializer looks the constants up by the values it read when it was created.
     *
     * @param change The class change
     * @return Whether to rebuild the registry
     */
    private static boolean affectsSerdes(ClassChangeEvent change) {
        if (change.strategy() == ReloadStrategy.RESTART) {
            return false;
        }
        if (!change.retiredLoaders().isEmpty()) {
            return true;
        }
        Set<String> changedClasses = new HashSet<>();
        Set<String> changedTypes = new HashSet<>();
        for (ClassChange classChange : change.changes()) {
            String className = classChange.className();
            if (className.endsWith(INTROSPECTION_SUFFIX)) {
                return true;
            }
            changedClasses.add(className);
            changedTypes.add(className);
            // an enum constant with a body is a class nested in the enum, which may override the value method; a
            // dollar sign that starts the simple name, as in a generated class, encloses nothing
            int simpleName = className.lastIndexOf('.') + 1;
            for (int i = className.lastIndexOf('$'); i > simpleName; i = className.lastIndexOf('$', i - 1)) {
                changedTypes.add(className.substring(0, i));
            }
        }
        return !changedTypes.isEmpty() && cachesEnumValues(changedTypes, changedClasses, change.newLoader());
    }

    /**
     * Whether a changed class is, is in the hierarchy of, or is named by, an enum whose deserializer caches the values
     * of its constants: one serialized by the value of a {@code @JsonValue} method or property, which the runtime enum
     * serde reads once per deserializer, unless an explicit creator reads it back, which the serde prefers. The value
     * method may be a default method of an interface the enum implements, so the hierarchy is matched, as the context
     * matches it for a bean definition, and it may leave the value to a helper class, so a class that the enum or a
     * type of its hierarchy names is matched too (see {@link #namesChangedClass(Class, Set)}). Only enum
     * introspections are loaded, which the generated references are themselves, through the loader of the new
     * generation, which sees the application's enums where the reloading thread's loader may not.
     *
     * @param typeNames The names of the changed classes and of the classes enclosing them
     * @param classNames The names of the changed classes alone
     * @param loader The loader of the new generation
     * @return Whether a deserializer created before the change may hold values the new bodies no longer return
     */
    private static boolean cachesEnumValues(Set<String> typeNames, Set<String> classNames, ClassLoader loader) {
        Collection<BeanIntrospection<Object>> introspections = BeanIntrospector.forClassLoader(loader).findIntrospections(
            reference -> (reference instanceof EnumBeanIntrospection<?> || typeNames.contains(reference.getName())) && reference.isPresent()
        );
        for (BeanIntrospection<?> introspection : introspections) {
            if (introspection instanceof EnumBeanIntrospection<?>
                && !readByCreator(introspection)
                && hasValueMember(introspection)
                && (inHierarchy(introspection.getBeanType(), typeNames) || namesChangedClass(introspection.getBeanType(), classNames))) {
                return true;
            }
        }
        return false;
    }

    private static boolean inHierarchy(Class<?> type, Set<String> typeNames) {
        for (Class<?> supertype : ClassUtils.resolveHierarchy(type)) {
            if (typeNames.contains(supertype.getName())) {
                return true;
            }
        }
        return false;
    }

    /**
     * Whether the class file of the enum, of a class nested in it, such as a constant with a body that overrides the
     * value method, or of a type of its hierarchy, names a changed class, as a value method that calls a helper class
     * does: redefining the helper alone changes what the method returns. The constant pools of the class files are
     * read, which hold each class a class uses by its internal name, in a class entry or in the descriptor of a field
     * or method it uses, and the names of the changed classes are matched whole: neither a class whose name only
     * starts with that of a changed one, nor a class nested beside a changed one, in the class that encloses both, nor
     * a class that only a string literal names, is matched. The nested classes are those that the class file of the
     * enum refers to, whatever a compiler names them, so that the enum is not initialized. Only the classes these types
     * name are matched, not those these classes call in turn, and the types of the platform are skipped. A class file
     * that its loader does not expose, that cannot be read, or that the parent of the loader that defined the class
     * also has, so that which of them the loader exposes is not known, counts as naming a changed class.
     *
     * @param type The enum
     * @param classNames The names of the changed classes
     * @return Whether the enum, a class nested in it or a type of its hierarchy names a changed class
     */
    private static boolean namesChangedClass(Class<?> type, Set<String> classNames) {
        List<String> internalNames = new ArrayList<>(classNames.size());
        for (String className : classNames) {
            internalNames.add(className.replace('.', '/'));
        }
        Set<String> nested = Set.of();
        for (Class<?> supertype : ClassUtils.resolveHierarchy(type)) {
            ClassLoader loader = supertype.getClassLoader();
            if (loader == null) {
                continue;
            }
            ConstantPool pool = ConstantPool.read(supertype.getName(), loader);
            if (pool == null || pool.names(internalNames)) {
                return true;
            }
            if (supertype == type) {
                nested = nestedClassNames(type, pool);
            }
        }
        for (String className : nested) {
            ConstantPool pool = ConstantPool.read(className.replace('/', '.'), type.getClassLoader());
            if (pool == null || pool.names(internalNames)) {
                return true;
            }
        }
        return false;
    }

    /**
     * @param type The enum
     * @param pool The constant pool of its class file
     * @return The internal names of the classes nested in the enum that its class file refers to
     */
    private static Set<String> nestedClassNames(Class<?> type, ConstantPool pool) {
        String nestedPrefix = type.getName().replace('.', '/') + '$';
        Set<String> nested = new LinkedHashSet<>();
        for (String className : pool.classNames()) {
            if (className.startsWith(nestedPrefix)) {
                nested.add(className);
            }
        }
        return nested;
    }

    /**
     * @param introspection The introspection of an enum
     * @return Whether an explicit creator reads the enum back, which the runtime enum serde prefers to the value
     * member, building no lookup of the values
     */
    private static boolean readByCreator(BeanIntrospection<?> introspection) {
        return introspection.getConstructor().isAnnotationPresent(Creator.class);
    }

    private static boolean hasValueMember(BeanIntrospection<?> introspection) {
        for (BeanMethod<?, ?> method : introspection.getBeanMethods()) {
            if (method.getAnnotationMetadata().hasDeclaredAnnotation(SerdeConfig.SerValue.class)) {
                return true;
            }
        }
        for (BeanProperty<?, ?> property : introspection.getBeanProperties()) {
            if (property.getAnnotationMetadata().hasDeclaredAnnotation(SerdeConfig.SerValue.class)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Recreates the serde registries the context holds, and with them the object mappers and other beans
     * that received one. Nothing is created that was not created already: a registry or a mapper nobody
     * asked for yet is built from the current definitions when it is first asked for.
     *
     * @param reason Why, for the log
     */
    private void rebuild(String reason) {
        if (!(beanContext instanceof WatchableBeanContext context)) {
            return;
        }
        List<BeanRegistration<SerdeRegistry>> registries = new ArrayList<>(beanContext.getActiveBeanRegistrations(SerdeRegistry.class));
        if (registries.isEmpty()) {
            return;
        }
        LOG.debug("Rebuilding the serde registry: {}", reason);
        ProviderHolders search = providerHolders(context);
        // found before anything is destroyed, while the graph still records what each of them received
        List<List<BeanRegistration<?>>> holdersByRegistry = search == null
            ? Collections.nCopies(registries.size(), List.of())
            : search.holdersOf(registries);
        List<List<BeanRegistration<?>>> order = search == null ? List.of() : search.recreationOrder(registries, holdersByRegistry);
        Set<Object> affected = recreateRegistries(context, registries, holdersByRegistry);
        if (affected != null) {
            recreateHolders(context, search, order, affected);
        }
    }

    /**
     * Recreates the registries.
     *
     * @param context The context
     * @param registries The registries
     * @param holdersByRegistry The holders of each registry, through a provider
     * @return The holders of the registries that were replaced, as the others hold what is still current, or
     * {@code null} when the context refused a recreation, as it would have stopped the running application
     */
    private @Nullable Set<Object> recreateRegistries(WatchableBeanContext context,
                                                     List<BeanRegistration<SerdeRegistry>> registries,
                                                     List<List<BeanRegistration<?>>> holdersByRegistry) {
        Set<Object> affected = Collections.newSetFromMap(new IdentityHashMap<>());
        for (int i = 0; i < registries.size(); i++) {
            BeanRegistration<SerdeRegistry> registry = registries.get(i);
            switch (recreate(context, registry.bean())) {
                case RECREATED -> holdersByRegistry.get(i).forEach(holder -> affected.add(holder.bean()));
                case REFUSED -> {
                    // the context kept it, since it would have stopped the running application, and counted the
                    // refusal, from which a development runtime restarts the application
                    LOG.debug("Serde registry {} not rebuilt: recreating it would stop the running application", registry.getBeanDefinition());
                    return null;
                }
                // KEPT: no dependency graph, or a registry registered at runtime: kept, and read again after a restart,
                // and the beans holding it through a provider keep what they resolved from it
                default -> LOG.debug("Serde registry {} not rebuilt: the context cannot recreate it and its dependents", registry.getBeanDefinition());
            }
        }
        return affected;
    }

    /**
     * Recreates the holders of the replaced registries, group by group, in their recreation order, until the context
     * refuses a recreation, as it would have stopped the running application: the restart that follows builds the
     * remaining holders again.
     *
     * @param context The context
     * @param search The search that found the holders
     * @param order The groups of holders of every registry, in the order to recreate them
     * @param affected The holders of the registries that were replaced
     */
    private void recreateHolders(WatchableBeanContext context, @Nullable ProviderHolders search, List<List<BeanRegistration<?>>> order, Set<Object> affected) {
        for (List<BeanRegistration<?>> group : order) {
            if (!recreateGroup(context, search, group, affected)) {
                return;
            }
        }
    }

    /**
     * Recreates the holders of a group of {@link ProviderHolders#recreationOrder(List, List)} that hold a registry
     * that was replaced. Holders that wait for each other are all destroyed, with the beans that received them, before
     * any is created again, so that none resolves, and keeps, another that is retired after it; the holders are then
     * created again, in the order of the group, and the beans that received them when they are next asked for, as the
     * dependents of a recreated bean are.
     *
     * <p>Where retiring them together would bypass what the context does when it recreates a bean, they are recreated
     * one by one by the context, and one of them may keep a retired other until the application restarts: when it
     * would destroy a running application lifecycle bean, which the context refuses to stop and restarts the
     * application for instead, or an executable method processor, which it gives its methods again, or when a holder
     * was registered at runtime, or is a bean of a definition of any qualifier created for one, which the context alone
     * creates again under it.</p>
     *
     * @return Whether to go on with the next group: false once the context refused a recreation
     */
    private boolean recreateGroup(WatchableBeanContext context, @Nullable ProviderHolders search, List<BeanRegistration<?>> group, Set<Object> affected) {
        List<BeanRegistration<?>> members = new ArrayList<>(group.size());
        for (BeanRegistration<?> holder : group) {
            // one destroyed with a holder recreated before it is created again when it is next asked for
            if (affected.contains(holder.bean()) && beanContext.findBeanRegistration(holder.bean()).isPresent()) {
                members.add(holder);
            }
        }
        if (members.size() == 1 || search == null) {
            return recreateOneByOne(context, members);
        }
        List<BeanRegistration<?>> retired = search.retiredWith(members, beanContext.getActiveBeanRegistrations(Object.class));
        BeanRegistration<?> kept = recreatedByTheContextOnly(retired, members);
        if (kept != null) {
            LOG.debug("Recreating one by one holders that wait for each other, since {} is recreated by the context only: one may keep another retired until the application restarts", kept.getBeanDefinition());
            return recreateOneByOne(context, members);
        }
        for (BeanRegistration<?> registration : retired) {
            if (beanContext.findBeanRegistration(registration.bean()).isPresent()) {
                beanContext.destroyBean(registration);
            }
        }
        for (BeanRegistration<?> holder : members) {
            beanContext.getBean(holder.getBeanDefinition());
        }
        LOG.debug("Recreated together {}, which hold a serde registry or a mapper and each other through providers", members);
        return true;
    }

    private boolean recreateOneByOne(WatchableBeanContext context, List<BeanRegistration<?>> holders) {
        for (BeanRegistration<?> holder : holders) {
            Recreation recreation = recreate(context, holder.bean());
            if (recreation == Recreation.REFUSED) {
                // kept and counted, as a registry is: the restart that follows builds the remaining holders again
                LOG.debug("{} not recreated: recreating it would stop the running application", holder.bean());
                return false;
            }
            if (recreation == Recreation.RECREATED) {
                LOG.debug("Recreated {}, which holds a serde registry or a mapper through a provider", holder.bean());
            }
            // otherwise destroyed with a holder recreated before it
        }
        return true;
    }

    /**
     * The first of the registrations to retire that only the context's recreation handles: a running application
     * lifecycle bean, an executable method processor, a holder registered at runtime, whose definition may only hand
     * back the instance it was given, or a holder of a definition of any qualifier, held under the qualifier it was
     * created for.
     */
    private static @Nullable BeanRegistration<?> recreatedByTheContextOnly(List<BeanRegistration<?>> retired, List<BeanRegistration<?>> members) {
        for (BeanRegistration<?> registration : retired) {
            Object bean = registration.bean();
            if ((bean instanceof ApplicationContextLifeCycle<?> lifeCycle && lifeCycle.isRunning()) || bean instanceof ExecutableMethodProcessor<?>) {
                return registration;
            }
        }
        for (BeanRegistration<?> holder : members) {
            BeanDefinition<?> definition = holder.getBeanDefinition();
            if (definition instanceof RuntimeBeanDefinition<?>
                || (definition instanceof DelegatingBeanDefinition<?> delegating && AnyQualifier.INSTANCE.equals(delegating.getTarget().getDeclaredQualifier()))) {
                return holder;
            }
        }
        return null;
    }

    /**
     * Recreates a bean, telling a recreation the context refused, because it would have stopped the running
     * application, apart from one of a bean the context does not hold or cannot recreate. The context counts a refusal
     * for the development runtime, which restarts the application.
     *
     * @param context The context
     * @param bean The bean
     * @return What became of the bean
     */
    private Recreation recreate(WatchableBeanContext context, Object bean) {
        long refusals = refusals();
        if (context.recreate(bean)) {
            return Recreation.RECREATED;
        }
        return refusals() > refusals ? Recreation.REFUSED : Recreation.KEPT;
    }

    /**
     * How many recreations the context refused on this thread because they would have stopped the running application.
     *
     * @return The refusals so far on this thread, or 0 for a context that refuses nothing
     */
    private long refusals() {
        return beanContext instanceof DefaultBeanContext context ? context.refusedRecreationsOnCurrentThread() : 0;
    }

    private @Nullable ProviderHolders providerHolders(WatchableBeanContext context) {
        if (context instanceof ConfigurableBeanContext configurable) {
            BeanDependencyGraph graph = configurable.findDependencyGraph().orElse(null);
            if (graph != null) {
                return new ProviderHolders(graph, beanContext.getActiveBeanRegistrations(Object.class));
            }
        }
        return null;
    }

    /**
     * What became of a bean the reloader asked the context to recreate.
     */
    private enum Recreation {
        /** Recreated, along with its dependents. */
        RECREATED,
        /** Kept, as the context does not hold it or cannot recreate it, or it was destroyed with another bean. */
        KEPT,
        /** Kept, as recreating it would have stopped the running application, and counted for a restart. */
        REFUSED
    }

    /**
     * What the constant pool of a class file refers to: the classes of its class entries, and those that the descriptors
     * of the fields and methods it uses and of the method types it holds name, as internal names decoded from the
     * modified UTF-8 the class file holds them in. Other strings of the pool, such as string literals, are left out.
     *
     * @param classNames The class entries: the names of the classes referred to, an array class by its descriptor
     * @param referenced The internal names of every class referred to, by a class entry or a descriptor
     */
    private record ConstantPool(List<String> classNames, Set<String> referenced) {

        private static final int MAGIC = 0xCAFEBABE;

        /**
         * @param className The binary name of the class
         * @param loader The loader that defines it
         * @return The constant pool, or {@code null} if the loader does not expose the class file, it cannot be read, or
         * it may not be the one the class was defined from
         */
        static @Nullable ConstantPool read(String className, ClassLoader loader) {
            String path = className.replace('.', '/') + ".class";
            ClassLoader parent = loader.getParent();
            if (parent != null && parent.getResource(path) != null) {
                // the loader defined the class itself although its parent has a class file of the name, as a
                // child-first loader does, so the class file it exposes, which may be its parent's, is not known to be
                // the one it defined the class from
                return null;
            }
            try (InputStream stream = loader.getResourceAsStream(path)) {
                return stream == null ? null : parse(new DataInputStream(new BufferedInputStream(stream)));
            } catch (IOException e) {
                LOG.debug("Could not read the class file of {}", className, e);
                return null;
            }
        }

        private static @Nullable ConstantPool parse(DataInputStream in) throws IOException {
            if (in.readInt() != MAGIC) {
                return null;
            }
            // the minor and the major version
            in.skipNBytes(4);
            int count = in.readUnsignedShort();
            String[] utf8 = new String[count];
            int[] classNameIndexes = new int[count];
            int[] descriptorIndexes = new int[count];
            int classes = 0;
            int descriptors = 0;
            int index = 1;
            while (index < count) {
                int tag = in.readUnsignedByte();
                switch (tag) {
                    case 1 -> utf8[index] = in.readUTF();
                    case 7 -> classNameIndexes[classes++] = in.readUnsignedShort();
                    case 12 -> {
                        // the name of the field or method, then its descriptor
                        in.skipNBytes(2);
                        descriptorIndexes[descriptors++] = in.readUnsignedShort();
                    }
                    case 16 -> descriptorIndexes[descriptors++] = in.readUnsignedShort();
                    case 8, 19, 20 -> in.skipNBytes(2);
                    case 15 -> in.skipNBytes(3);
                    case 3, 4, 9, 10, 11, 17, 18 -> in.skipNBytes(4);
                    case 5, 6 -> in.skipNBytes(8);
                    default -> {
                        return null;
                    }
                }
                // a long or a double takes two entries
                index += tag == 5 || tag == 6 ? 2 : 1;
            }
            List<String> classNames = strings(utf8, classNameIndexes, classes);
            List<String> descriptorStrings = strings(utf8, descriptorIndexes, descriptors);
            if (classNames == null || descriptorStrings == null) {
                return null;
            }
            Set<String> referenced = new HashSet<>();
            for (String className : classNames) {
                if (className.startsWith("[")) {
                    addObjectTypes(className, referenced);
                } else {
                    referenced.add(className);
                }
            }
            for (String descriptor : descriptorStrings) {
                addObjectTypes(descriptor, referenced);
            }
            return new ConstantPool(classNames, referenced);
        }

        /**
         * @return The strings at the indexes, or {@code null} if one of them is not a string of the pool, as in a
         * malformed class file, which is one that cannot be read
         */
        private static @Nullable List<String> strings(String[] utf8, int[] indexes, int length) {
            List<String> strings = new ArrayList<>(length);
            for (int i = 0; i < length; i++) {
                int index = indexes[i];
                if (index <= 0 || index >= utf8.length || utf8[index] == null) {
                    return null;
                }
                strings.add(utf8[index]);
            }
            return strings;
        }

        /**
         * Adds the internal names of the classes a descriptor holds: each after an {@code L} that starts a type,
         * up to the semicolon that ends it. The descriptor is read type by type, so that an {@code L} within a
         * name starts nothing.
         *
         * @param descriptor The descriptor of a field, a method, a method type or an array class
         * @param names Where to add the names
         */
        private static void addObjectTypes(String descriptor, Set<String> names) {
            int i = 0;
            while (i < descriptor.length()) {
                if (descriptor.charAt(i) == 'L') {
                    int end = descriptor.indexOf(';', i);
                    if (end < 0) {
                        return;
                    }
                    names.add(descriptor.substring(i + 1, end));
                    i = end + 1;
                } else {
                    // a parenthesis, an array dimension or a primitive type
                    i++;
                }
            }
        }

        /**
         * Whether the class refers to one of the classes, by its whole name: in a class entry, or in the descriptor of
         * an array class, a field, a method or a method type. A class that is used, called, created, cast to or read
         * from is referred to so; one that only a generic signature or a string literal names is not.
         *
         * @param internalNames The internal names of classes
         * @return Whether the class refers to one of them
         */
        boolean names(List<String> internalNames) {
            for (String internalName : internalNames) {
                if (referenced.contains(internalName)) {
                    return true;
                }
            }
            return false;
        }
    }
}
