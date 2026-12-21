package com.magmaguy.magmacore.nightbreak;

import java.util.*;
import java.util.function.Predicate;

import static com.magmaguy.magmacore.nightbreak.NightbreakPluginCatalog.*;

/** Only installed participants contribute. A suggested plugin never adds its own recommendations. */
record SetupRecommendations(Map<String, Recommendation> plugins, Map<String, Recommendation> links) {
    static SetupRecommendations collect(Collection<String> owners, Predicate<Entry> offer) {
        var merged = new HashMap<String, Recommendation>();
        for (String owner : owners) {
            for (var item : recommendationsFor(owner)) {
                merged.merge(item.slug(), item, (a, b) -> rank(a) <= rank(b) ? a : b);
            }
        }
        var plugins = new LinkedHashMap<String, Recommendation>();
        var links = new LinkedHashMap<String, Recommendation>();
        merged.values().stream().sorted(Comparator.comparingInt(SetupRecommendations::rank)
                .thenComparingInt(item -> priority(item.slug())).thenComparing(Recommendation::slug))
                .forEach(item -> {
                    // Required dependencies have their own installation instructions.
                    if (item.relationType() == RelationType.REQUIRED) return;
                    var entry = item.entry().orElseThrow();
                    if (!offer.test(entry)) return;
                    if (entry.sourceType() == SourceType.EXTERNAL) {
                        var dependencies = item.dependencyNotes().stream()
                                .filter(dep -> dep.entry().filter(offer).isPresent()).toList();
                        links.put(item.slug(), new Recommendation(item.slug(), item.relationType(), dependencies));
                    } else if (NightbreakPluginInstaller.released(item.slug())) {
                        plugins.put(item.slug(), item);
                    }
                });
        return new SetupRecommendations(plugins, links);
    }

    private static int rank(Recommendation item) {
        return switch (item.relationType()) {
            case REQUIRED -> 0;
            case RECOMMENDED -> 1;
            case ENCOURAGED -> 2;
        };
    }

    private static int priority(String slug) {
        return switch (slug) {
            case "freeminecraftmodels" -> 0;
            case "resourcepackmanager" -> 1;
            case "betterstructures" -> 2;
            default -> 3;
        };
    }

    Set<String> candidates() {
        var ids = new LinkedHashSet<>(plugins.keySet());
        for (var link : links.values()) {
            ids.add(link.slug());
            for (var dependency : link.dependencyNotes()) ids.add(dependency.slug());
        }
        return ids;
    }

    boolean additional(String slug) {
        return plugins.get(slug).relationType() == RelationType.ENCOURAGED;
    }
}
