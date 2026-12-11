package com.outagesense.grouping;

import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Models directed service-to-dependency relationships so alerts across connected services
 * (for example, {@code api-gateway -> order-service -> payment-db}) can be grouped into
 * a single {@link Incident}.
 */
public class ServiceDependencyGraph {

    private final Map<String, Set<String>> dependencies = new HashMap<>();

    /**
     * Creates an empty dependency graph.
     */
    public ServiceDependencyGraph() {
    }

    /**
     * Creates a dependency graph initialized with the given adjacency map.
     *
     * @param adjacency map from caller service to its direct dependencies
     */
    public ServiceDependencyGraph(Map<String, Set<String>> adjacency) {
        Objects.requireNonNull(adjacency, "adjacency must not be null");
        adjacency.forEach((service, deps) -> {
            if (deps != null) {
                deps.forEach(dep -> addDependency(service, dep));
            }
        });
    }

    /**
     * Returns the default 4-service topology used by OutageSense's sample log scenario.
     *
     * @return default {@link ServiceDependencyGraph}
     */
    public static ServiceDependencyGraph defaultTopology() {
        ServiceDependencyGraph graph = new ServiceDependencyGraph();
        graph.addDependency("api-gateway", "order-service");
        graph.addDependency("order-service", "payment-db");
        return graph;
    }

    /**
     * Registers that {@code caller} depends on {@code dependency}.
     *
     * @param caller     upstream caller service
     * @param dependency downstream dependency service
     */
    public void addDependency(String caller, String dependency) {
        if (caller == null || caller.isBlank() || dependency == null || dependency.isBlank()) {
            throw new IllegalArgumentException("Service names must not be null or blank");
        }
        dependencies.computeIfAbsent(caller.trim(), ignored -> new HashSet<>()).add(dependency.trim());
    }

    /**
     * Returns the direct dependencies of {@code service}.
     *
     * @param service service name
     * @return immutable set of direct dependencies
     */
    public Set<String> dependenciesOf(String service) {
        if (service == null) {
            return Set.of();
        }
        return Collections.unmodifiableSet(dependencies.getOrDefault(service, Set.of()));
    }

    /**
     * Returns {@code true} if {@code serviceA} and {@code serviceB} are the same service,
     * one directly depends on the other, or both share a common direct dependency.
     *
     * @param serviceA first service name
     * @param serviceB second service name
     * @return {@code true} if the two services are related
     */
    public boolean areRelated(String serviceA, String serviceB) {
        if (serviceA == null || serviceB == null) {
            return false;
        }
        if (serviceA.equals(serviceB)) {
            return true;
        }
        Set<String> depsA = dependenciesOf(serviceA);
        Set<String> depsB = dependenciesOf(serviceB);

        if (depsA.contains(serviceB) || depsB.contains(serviceA)) {
            return true;
        }
        for (String dep : depsA) {
            if (depsB.contains(dep)) {
                return true;
            }
        }
        return false;
    }
}
