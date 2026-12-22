package com.magmaguy.magmacore.enchantments;

import com.magmaguy.magmacore.scripting.ScriptHook;
import com.magmaguy.magmacore.util.ItemDataReader;
import org.bukkit.entity.*;
import org.bukkit.event.*;
import org.bukkit.event.entity.*;
import org.bukkit.event.player.*;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.metadata.FixedMetadataValue;
import org.bukkit.plugin.Plugin;
import java.util.*;

/** Accepted Bukkit inputs share one elected provider. Plugin-owned attacks supply their own captured source. */
public final class EnchantmentInputs implements Listener {
    public static final ScriptHook ATTACK = new ScriptHook("on_attack_entity");
    public static final ScriptHook PROJECTILE_HIT = new ScriptHook("on_projectile_hit");
    public static final ScriptHook TAKE_DAMAGE = new ScriptHook("on_take_damage");
    /**
     * A hit is about to land on the wearer, with its damage settled by every plugin that listens below
     * {@link EventPriority#HIGHEST} (EliteMobs sets what an elite deals at NORMAL). The script may cancel it or set
     * its damage through {@code context.event}; {@code context.target} is the attacker, for items as for sets.
     * {@link #TAKE_DAMAGE} still follows for a hit that lands.
     */
    public static final ScriptHook BEFORE_TAKE_DAMAGE = new ScriptHook("on_before_take_damage");
    public static final ScriptHook RIGHT_CLICK = new ScriptHook("on_right_click");
    public static final ScriptHook LEFT_CLICK = new ScriptHook("on_left_click");
    public static final ScriptHook SHIFT_RIGHT_CLICK = new ScriptHook("on_shift_right_click");
    public static final ScriptHook SHIFT_LEFT_CLICK = new ScriptHook("on_shift_left_click");
    public static final ScriptHook BREAK_BLOCK = new ScriptHook("on_break_block");
    public static final ScriptHook CHAT = new ScriptHook("on_chat");
    public static final ScriptHook SNEAK = new ScriptHook("on_sneak");
    public static final ScriptHook PROJECTILE_LAUNCH = new ScriptHook("on_projectile_launch");
    /**
     * A worn item was put on, or was already on when the player joined, respawned, changed world or the effect
     * reloaded. The activation lasts while the item stays in that armor slot (see {@link WornEffects}).
     */
    public static final ScriptHook EQUIP = new ScriptHook("on_equip");
    /**
     * An empty main hand swung at the air, or right-clicked a block that does nothing when clicked. Delivered to the
     * items in the armor slots, so a worn item can carry a power.
     */
    public static final ScriptHook EMPTY_HAND_CLICK = new ScriptHook("on_empty_hand_click");
    public static final Set<ScriptHook> HOOKS = Set.of(ATTACK, PROJECTILE_HIT, TAKE_DAMAGE, BEFORE_TAKE_DAMAGE,
            RIGHT_CLICK, LEFT_CLICK, SHIFT_RIGHT_CLICK, SHIFT_LEFT_CLICK, BREAK_BLOCK, CHAT, SNEAK, PROJECTILE_LAUNCH,
            EQUIP, EMPTY_HAND_CLICK, ScriptHook.ON_TICK, ScriptHook.ON_ZONE_ENTER, ScriptHook.ON_ZONE_LEAVE);
    /** Source fact marking an {@link #EQUIP} activation, which always ends when its item leaves the slot. */
    static final String WORN_FACT = "worn";
    /** Source fact holding the hit of a {@link #BEFORE_TAKE_DAMAGE} input: amount, health and cause. */
    static final String DAMAGE_FACT = "damage";
    /** A worn effect lasts while its item is worn; this only satisfies the positive lifetime every action has. */
    static final long WORN_LIFETIME = Long.MAX_VALUE / 2;
    private static final String SHOT = "nightbreak_enchantment_shot";
    private static final String SET_SHOT = "nightbreak_enchantment_set_shot";
    private static final String EXPLICIT_DAMAGE = "nightbreak_enchantment_explicit_damage";
    private static final String OWNED_DAMAGE_EVENTS = "nightbreak_enchantment_owned_damage_events";
    private static final String DAMAGE_OBSERVER = "nightbreak_enchantment_damage_observer";
    private final Plugin plugin;
    private final String namespace;
    // One line per player and reason: a new kind of rejection still reaches the log after an earlier one was reported.
    private final Set<String> warned = new HashSet<>();
    private final ProviderElection election;

    EnchantmentInputs(Plugin plugin, String namespace) {
        this.plugin = plugin;
        this.namespace = namespace;
        this.election = new ProviderElection(plugin, namespace);
    }
    void clearWarnings() { warned.clear(); }

    static boolean isInteraction(ScriptHook hook) {
        return hook.equals(RIGHT_CLICK) || hook.equals(LEFT_CLICK)
                || hook.equals(SHIFT_RIGHT_CLICK) || hook.equals(SHIFT_LEFT_CLICK) || hook.equals(EMPTY_HAND_CLICK);
    }

    public static Map<String,Object> copySnapshot(Map<String,Object> snapshot) { return EnchantmentValues.copy(snapshot); }

    /** Marks only this programmatic event, including nested events, across shaded input owners. */
    public static void markExplicitDamage(Plugin owner, EntityDamageByEntityEvent event) {
        EnchantmentProviders.requireServerThread();
        Map<Object, Boolean> events = null;
        for (var value : event.getDamager().getMetadata(OWNED_DAMAGE_EVENTS)) {
            if (value.getOwningPlugin() == owner && value.value() instanceof Map<?, ?> existing) {
                @SuppressWarnings("unchecked") Map<Object, Boolean> owned = (Map<Object, Boolean>) existing;
                events = owned;
                break;
            }
        }
        if (events == null) {
            events = new WeakHashMap<>();
            event.getDamager().setMetadata(OWNED_DAMAGE_EVENTS, new FixedMetadataValue(owner, events));
        }
        events.put(event, Boolean.TRUE);
    }

    /**
     * Whether a plugin applied this hit on purpose (a burn, an arc, a counter) rather than the player
     * swinging or shooting. Input owners use it so programmatic damage is never read as an attack.
     */
    public static boolean isExplicitDamage(EntityDamageByEntityEvent event) {
        if (event.getDamager().getMetadata(OWNED_DAMAGE_EVENTS).stream()
                .anyMatch(value -> value.value() instanceof Map<?, ?> events && events.containsKey(event))) return true;
        Player actor = damageActor(event);
        return actor != null && actor.hasMetadata(EXPLICIT_DAMAGE);
    }

    /** Uses the elected native input observer; a cancelled or absent hit is not an applied effect. */
    public static boolean applyExplicitDamage(Plugin owner, Player actor, LivingEntity target, Runnable damage) {
        EnchantmentProviders.requireServerThread();
        var existing = actor.getMetadata(DAMAGE_OBSERVER).stream()
                .filter(value -> value.value() instanceof Deque<?>).findFirst().orElse(null);
        @SuppressWarnings("unchecked")
        Deque<java.util.function.Consumer<EntityDamageByEntityEvent>> observers = existing == null ? new ArrayDeque<>()
                : (Deque<java.util.function.Consumer<EntityDamageByEntityEvent>>) existing.value();
        Plugin registrationOwner = existing == null ? owner : existing.getOwningPlugin();
        boolean[] observed = {false}, accepted = {false};
        java.util.function.Consumer<EntityDamageByEntityEvent> observer = event -> {
            if (observed[0] || event.getEntity() != target || damageActor(event) != actor) return;
            observed[0] = true;
            accepted[0] = !event.isCancelled() && event.getFinalDamage() > 0;
        };
        if (existing == null) actor.setMetadata(DAMAGE_OBSERVER, new FixedMetadataValue(owner, observers));
        observers.addLast(observer);
        try { runExplicitDamage(owner, actor, damage); return accepted[0]; }
        finally {
            observers.removeLastOccurrence(observer);
            if (observers.isEmpty()) actor.removeMetadata(DAMAGE_OBSERVER, registrationOwner);
        }
    }

    private boolean elected() { return election.elected(); }

    /** One shaded copy routes Bukkit inputs: the first compatible action provider in namespace order. */
    static boolean elected(Plugin plugin, String namespace) {
        return EnchantmentProviders.providers().stream().filter(provider -> provider.compatible()
                        && provider.capabilities().contains(EnchantmentActions.CAPABILITY))
                .findFirst().map(provider -> provider.namespace().equals(namespace)
                        && provider.plugin().equals(plugin.getName())).orElse(false);
    }

    /** The snapshot carries Bukkit/JDK values only, including pinned definition revisions and consumed ammunition. */
    public static Map<String, Object> capture(Player actor, ItemStack item, EnchantmentDefinition.Slot slot,
            int inventorySlot, ItemStack ammunition, String attackKind, UUID attackId) {
        return capture(actor, item, slot, inventorySlot, ammunition, attackKind, attackId, new InputFacts(actor));
    }

    private static Map<String, Object> capture(Player actor, ItemStack item, EnchantmentDefinition.Slot slot,
            int inventorySlot, ItemStack ammunition, String attackKind, UUID attackId, InputFacts inputFacts) {
        EnchantmentProviders.requireServerThread();
        if (inputFacts.equipment != null) item = inputFacts.equipment.get(slot.name());
        if (!mayCarryEnchantments(item)) return Map.of();
        var levels = EnchantmentItemData.read(item.getItemMeta());
        if (levels.isEmpty()) return Map.of();
        EnchantmentItemProfile profile = EnchantmentItems.classify(item);
        List<Map<String,Object>> effects = new ArrayList<>();
        for (var entry : new TreeMap<>(levels).entrySet()) {
            var resolved = EnchantmentDefinitions.resolve(entry.getKey());
            // A disabled or missing enchantment does nothing; the item's other enchantments still work.
            if (resolved == null || !resolved.available()) continue;
            var definition = resolved.definition();
            if (entry.getValue() < 1)
                throw new IllegalArgumentException("Invalid level for " + entry.getKey());
            if (!definition.validSlots().isEmpty() && !definition.validSlots().contains(slot)) continue;
            if (!definition.itemTypes().isEmpty() && !definition.itemTypes().contains(profile.type())) continue;
            if (!definition.attackKinds().isEmpty() && !definition.attackKinds().contains(attackKind)) continue;
            if (!resolved.provider().capabilities().contains(EnchantmentActions.CAPABILITY)) continue;
            // A set never runs per piece; dispatchSets runs it once while every piece is worn.
            if (definition.isSet()) continue;
            effects.add(Map.of("id", definition.id(), "level", entry.getValue(),
                    "generation", resolved.provider().generation(), "revision", resolved.provider().revision()));
        }
        if (effects.isEmpty()) return Map.of();
        Map<String,Object> facts = new LinkedHashMap<>();
        facts.put("item", item.clone()); facts.put("inventory_slot", inventorySlot); facts.put("slot", slot.name());
        inputFacts.capture();
        facts.put("equipment", inputFacts.equipment); facts.put("attack_kind", attackKind);
        facts.put("providers", inputFacts.providers);
        if (ammunition != null && !ammunition.getType().isAir()) facts.put("ammunition", ammunition.clone());
        return EnchantmentValues.copy(Map.of("attack", attackId, "actor", actor.getUniqueId(),
                "world", actor.getWorld().getUID(), "facts", facts, "effects", effects));
    }

    /** The checks capture makes before reading meta; an item failing them never yields a source. */
    private static boolean mayCarryEnchantments(ItemStack item) {
        return item != null && !item.getType().isAir() && item.getType() != org.bukkit.Material.ENCHANTED_BOOK
                && ItemDataReader.mayCarry(item, EnchantmentItemData.ROOT);
    }

    private static final class InputFacts {
        private final Player actor;
        private Map<String, ItemStack> equipment;
        private Map<String, Object> providers;
        private RuntimeException failure;

        private InputFacts(Player actor) { this.actor = actor; }

        private void capture() {
            if (failure != null) throw failure;
            if (providers != null) return;
            if (equipment == null) equipment = EnchantmentActions.captureEquipment(actor);
            try {
                providers = EnchantmentActions.captureProviderFacts(actor.getUniqueId(), equipment);
            } catch (RuntimeException rejected) {
                failure = rejected;
                throw rejected;
            }
        }
    }

    /** Called after the base action succeeds. A stale or failed optional effect cannot replay the base action. */
    public static boolean dispatch(Plugin owner, Map<String,Object> captured, ScriptHook hook, LivingEntity target, String stage) {
        return dispatch(owner, captured, hook, target, stage, false);
    }

    /**
     * Starts each worn effect of one armor piece. The activation lasts while the piece stays in its slot, whatever
     * lifetime_ticks says (that limits the effect's other inputs); starting it again replaces the one already running.
     */
    static void dispatchWorn(Plugin owner, Map<String, Object> captured, String stage) {
        if (captured.isEmpty()) return;
        Map<String, Object> source = new LinkedHashMap<>(captured);
        Map<String, Object> facts = new LinkedHashMap<>(EnchantmentValues.copy((Map<?, ?>) captured.get("facts")));
        facts.put(WORN_FACT, true);
        source.put("facts", facts);
        dispatch(owner, source, EQUIP, null, stage, true);
    }

    /** Captures one armor slot for a worn effect, or an empty map when it carries no effect for that slot. */
    static Map<String, Object> captureWorn(Player actor, EnchantmentDefinition.Slot slot) {
        int index = inventoryIndex(actor, slot);
        return capture(actor, actor.getInventory().getItem(index), slot, index, null, "", UUID.randomUUID());
    }

    private static boolean dispatch(Plugin owner, Map<String,Object> captured, ScriptHook hook, LivingEntity target,
                                    String stage, boolean worn) {
        return dispatch(owner, captured, hook, target, stage, worn, null);
    }

    /**
     * With a {@code hit}, each effect is told the hit as the effects before it left it and answers it in turn; once
     * one cancels the hit the rest are not asked.
     */
    private static boolean dispatch(Plugin owner, Map<String,Object> captured, ScriptHook hook, LivingEntity target,
                                    String stage, boolean worn, Hit hit) {
        EnchantmentProviders.requireServerThread();
        if (captured.isEmpty()) return false;
        boolean cancelled = false;
        Map<String,Object> snapshot = EnchantmentValues.copy(captured);
        for (Object raw : (List<?>) snapshot.get("effects")) {
            if (hit != null && hit.over()) break;
            Map<?,?> effect = (Map<?,?>) raw;
            String id = (String) effect.get("id");
            try {
                var resolved = EnchantmentDefinitions.resolve(id);
                if (resolved == null || !resolved.available() || !resolved.provider().generation().equals(effect.get("generation"))
                        || !Long.valueOf(resolved.provider().revision()).equals(effect.get("revision"))) continue;
                int level = (Integer) effect.get("level");
                Object authoredLifetime = resolved.definition().parametersAt(level).get("lifetime_ticks");
                // Numeric-only definitions never need an activation. A one-tick probe is rejected by
                // the provider before allocation when the requested action hook is absent.
                long lifetime = worn ? WORN_LIFETIME : authoredLifetime == null ? 1 : lifetime(authoredLifetime);
                Map<String, Object> facts = EnchantmentValues.copy((Map<?,?>) snapshot.get("facts"));
                if (hit != null) {
                    facts = new LinkedHashMap<>(facts);
                    facts.put(DAMAGE_FACT, hit.facts());
                }
                var source = new EnchantmentActions.Source((UUID) snapshot.get("attack"), (UUID) snapshot.get("actor"),
                        (UUID) snapshot.get("world"), lifetime, facts);
                var action = EnchantmentActions.begin(resolved, level, source, hook);
                if (action != null) {
                    action.dispatchFinal(stage, hook, target == null ? null : target.getUniqueId());
                    cancelled |= action.cancelledInput();
                    if (hit != null) hit.answer(action);
                }
            } catch (RuntimeException failure) {
                owner.getLogger().warning("Optional enchantment " + id + " failed for attack "
                        + snapshot.get("attack") + ": " + failure.getMessage());
            }
        }
        return cancelled;
    }

    /**
     * Runs the hook of each complete set the actor wears, once for this input. Completion is checked against
     * the equipment worn now, so a projectile counts the sets worn when it lands. The source item is the
     * set's first piece in slot order; context.set lists its pieces. Returns whether a script cancelled the input.
     */
    public static boolean dispatchSets(Plugin owner, Player actor, ScriptHook hook, LivingEntity target, String stage) {
        return dispatchSets(owner, actor, hook, target, stage, Map.of());
    }

    private static boolean dispatchSets(Plugin owner, Player actor, ScriptHook hook, LivingEntity target,
                                        String stage, Map<String, Object> inputFacts) {
        return dispatchSets(owner, actor, hook, target, () -> stage, inputFacts);
    }

    /** The stage is only built once a complete set is worn, so inputs without sets skip the random id. */
    private static boolean dispatchSets(Plugin owner, Player actor, ScriptHook hook, LivingEntity target,
                                        java.util.function.Supplier<String> stageSupplier, Map<String, Object> inputFacts) {
        return dispatchSets(owner, actor, hook, target, stageSupplier, inputFacts, null);
    }

    private static boolean dispatchSets(Plugin owner, Player actor, ScriptHook hook, LivingEntity target,
                                        java.util.function.Supplier<String> stageSupplier, Map<String, Object> inputFacts,
                                        Hit hit) {
        EnchantmentProviders.requireServerThread();
        // Read the sets from the worn stacks first and detach copies only when a set is complete: reading
        // never changes a stack, and nothing runs between the two reads, so the copies hold the same items.
        Map<String, ItemStack> worn = EnchantmentActions.wornEquipment(actor);
        List<ItemSets.Active> sets;
        try { sets = ItemSets.active(worn, EnchantmentDefinitions::resolve); }
        catch (RuntimeException failure) {
            owner.getLogger().warning("Item sets could not be read for " + actor.getName() + ": " + failure.getMessage());
            return false;
        }
        if (sets.isEmpty()) return false;
        Map<String, ItemStack> equipment = EnchantmentActions.captureEquipment(actor);
        String stage = stageSupplier.get();
        UUID attack = UUID.randomUUID();
        Map<String, Object> providers = null;
        boolean cancelled = false;
        for (var active : sets) {
            if (hit != null && hit.over()) break;
            var resolved = active.resolved();
            if (!resolved.provider().capabilities().contains(EnchantmentActions.CAPABILITY)) continue;
            try {
                if (providers == null) providers = EnchantmentActions.captureProviderFacts(actor.getUniqueId(), equipment);
                var set = active.set();
                Map<String, Object> pieces = new LinkedHashMap<>();
                set.pieces().forEach((slot, piece) -> pieces.put(slot.name(),
                        Map.of("name", piece, "inventory_slot", inventoryIndex(actor, slot))));
                Map<String, Object> facts = new LinkedHashMap<>(inputFacts);
                facts.put("item", equipment.get(set.anchor().name()));
                facts.put("inventory_slot", inventoryIndex(actor, set.anchor()));
                facts.put("slot", set.anchor().name());
                facts.put("equipment", equipment);
                facts.put("attack_kind", "");
                facts.put("providers", providers);
                facts.put("set", Map.of("id", active.id(), "level", active.level(), "pieces", pieces,
                        "name", set.name().isEmpty() ? resolved.definition().name() : set.name()));
                Map<String, Object> effect = Map.of("id", active.id(), "level", active.level(),
                        "generation", resolved.provider().generation(), "revision", resolved.provider().revision());
                cancelled |= dispatch(owner, Map.of("attack", attack, "actor", actor.getUniqueId(),
                        "world", actor.getWorld().getUID(), "facts", facts, "effects", List.of(effect)),
                        hook, target, stage + "/" + active.id(), false, hit);
            } catch (RuntimeException failure) {
                owner.getLogger().warning("Item set " + active.id() + " failed for " + actor.getName() + ": " + failure.getMessage());
            }
        }
        return cancelled;
    }

    private static int inventoryIndex(Player player, EnchantmentDefinition.Slot slot) {
        return switch (slot) {
            case MAINHAND -> player.getInventory().getHeldItemSlot(); case OFFHAND -> 40;
            case HEAD -> 39; case CHEST -> 38; case LEGS -> 37; case FEET -> 36;
        };
    }

    private static long lifetime(Object authored) {
        if (!(authored instanceof Number number) || !Double.isFinite(number.doubleValue())
                || number.doubleValue() < 1 || number.doubleValue() >= Long.MAX_VALUE
                || number.doubleValue() != Math.rint(number.doubleValue()))
            throw new IllegalArgumentException("lifetime_ticks must be a positive whole number");
        return number.longValue();
    }

    /** Suppresses automatic intake while the gameplay owner applies and explicitly attributes a hit. */
    public static void runExplicitDamage(Plugin owner, Player actor, Runnable damage) {
        EnchantmentProviders.requireServerThread();
        var previous = actor.getMetadata(EXPLICIT_DAMAGE).stream().filter(value -> value.getOwningPlugin() == owner).findFirst().orElse(null);
        actor.setMetadata(EXPLICIT_DAMAGE, new FixedMetadataValue(owner, true));
        try { damage.run(); }
        finally {
            actor.removeMetadata(EXPLICIT_DAMAGE, owner);
            if (previous != null) actor.setMetadata(EXPLICIT_DAMAGE, previous);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void shoot(EntityShootBowEvent event) {
        if (!(event.getEntity() instanceof Player player) || !(event.getProjectile() instanceof Projectile projectile) || !elected()) return;
        EquipmentSlot hand = event.getHand();
        // The bow and the consumed ammunition are separate sources: a bow that cannot be captured (for example one
        // with a malformed enchantment record) must not silently cancel the ammunition's own effects.
        try {
            var captured = capture(player, event.getBow(), slot(hand), inventorySlot(player, hand),
                    event.shouldConsumeItem() ? event.getConsumable() : null, "", projectile.getUniqueId());
            projectile.setMetadata(SHOT, new FixedMetadataValue(plugin, captured));
        } catch (RuntimeException invalid) { warn(player, invalid); }
        try {
            if (event.shouldConsumeItem() && projectile instanceof AbstractArrow) {
                var ammunition = capture(player, event.getConsumable(), slot(hand), inventorySlot(player, hand),
                        event.getConsumable(), "", projectile.getUniqueId());
                if (!ammunition.isEmpty()) {
                    var source = new LinkedHashMap<String, Object>(ammunition);
                    var facts = new LinkedHashMap<String, Object>(EnchantmentValues.copy((Map<?, ?>) ammunition.get("facts")));
                    facts.remove("inventory_slot"); // Ammunition is consumed; it is not the item in the bow's slot.
                    facts.put("projectile", projectile.getUniqueId());
                    source.put("facts", facts);
                    // Bow events run before the arrow is added to the world. Keep the
                    // consumed ammunition snapshot, but expose the launch only once
                    // ordinary entity lookup and action ownership can resolve it.
                    org.bukkit.Bukkit.getScheduler().runTask(plugin, () -> {
                        if (!projectile.isValid()
                                || org.bukkit.Bukkit.getEntity(projectile.getUniqueId()) != projectile || !elected()) return;
                        dispatch(plugin, source, PROJECTILE_LAUNCH, null, "launch");
                    });
                }
            }
        } catch (RuntimeException invalid) { warn(player, invalid); }
        // Sets react to the launch once the projectile is in the world, like the ammunition above.
        org.bukkit.Bukkit.getScheduler().runTask(plugin, () -> {
            if (!projectile.isValid() || !player.isOnline() || !elected()) return;
            dispatchSets(plugin, player, PROJECTILE_LAUNCH, null, projectile.getUniqueId() + "/launch",
                    Map.of("projectile", projectile.getUniqueId()));
        });
    }

    /** One activation per definition per physical input, with validated equipment contributions. */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void sneak(PlayerToggleSneakEvent event) {
        if (!event.isSneaking() || !elected()) return;
        Player actor = event.getPlayer();
        UUID attack = UUID.randomUUID();
        Map<String, Map<String, Object>> sources = new TreeMap<>();
        Map<String, Map<?, ?>> effects = new TreeMap<>();
        Map<String, Integer> totals = new TreeMap<>();
        InputFacts inputFacts = new InputFacts(actor);
        int heldSlot = actor.getInventory().getHeldItemSlot();
        for (var slot : EnchantmentDefinition.Slot.values()) {
            int index = switch (slot) {
                case MAINHAND -> heldSlot; case OFFHAND -> 40;
                case HEAD -> 39; case CHEST -> 38; case LEGS -> 37; case FEET -> 36;
            };
            try {
                var captured = capture(actor, actor.getInventory().getItem(index), slot, index, null, "", attack, inputFacts);
                if (captured.isEmpty()) continue;
                for (Object raw : (List<?>) captured.get("effects")) {
                    var effect = (Map<?, ?>) raw;
                    String id = (String) effect.get("id");
                    sources.putIfAbsent(id, captured);
                    effects.putIfAbsent(id, effect);
                    totals.merge(id, (Integer) effect.get("level"), Math::addExact);
                }
            } catch (RuntimeException invalid) { warn(actor, invalid); }
        }
        for (var entry : sources.entrySet()) {
            var source = new LinkedHashMap<String, Object>(entry.getValue());
            var facts = new LinkedHashMap<String, Object>(EnchantmentValues.copy((Map<?, ?>) source.get("facts")));
            facts.put("equipped_levels", totals);
            source.put("facts", facts);
            source.put("effects", List.of(effects.get(entry.getKey())));
            dispatch(plugin, source, SNEAK, null, "sneak");
        }
        dispatchSets(plugin, actor, SNEAK, null, attack.toString());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = false)
    public void attack(EntityDamageByEntityEvent event) {
        // Model/proxy APIs subclass the Bukkit event for previews and forward a separate native
        // damage call. Only that final call is an automatic proc source; owners can dispatch explicitly.
        if (event.getClass() != EntityDamageByEntityEvent.class) return;
        Player actor = damageActor(event);
        if (actor == null || !elected()) return;
        for (var value : actor.getMetadata(DAMAGE_OBSERVER))
            if (value.value() instanceof Deque<?> observers
                    && observers.peekLast() instanceof java.util.function.Consumer<?> observer) {
                @SuppressWarnings("unchecked") var typed = (java.util.function.Consumer<EntityDamageByEntityEvent>) observer;
                typed.accept(event);
            }
        if (isExplicitDamage(event)) return;
        if (event.isCancelled() || event.getFinalDamage() <= 0 || !(event.getEntity() instanceof LivingEntity target)) return;
        if (event.getDamager() instanceof Player player) {
            fire(player, player.getInventory().getItemInMainHand(), EnchantmentDefinition.Slot.MAINHAND,
                    player.getInventory().getHeldItemSlot(), ATTACK, target);
            dispatchSets(plugin, player, ATTACK, target, () -> UUID.randomUUID().toString(), Map.of());
        } else if (event.getDamager() instanceof Projectile projectile && projectile.getShooter() instanceof Player player) {
            // Any projectile counts for sets, once per target it hits.
            String setClaim = SET_SHOT + "_" + target.getUniqueId();
            if (!projectile.hasMetadata(setClaim)) {
                projectile.setMetadata(setClaim, new FixedMetadataValue(plugin, true));
                dispatchSets(plugin, player, PROJECTILE_HIT, target, projectile.getUniqueId() + "/" + target.getUniqueId());
            }
            for (var metadata : projectile.getMetadata(SHOT)) {
                if (metadata.value() instanceof Map<?,?> source && !source.isEmpty()) {
                    // A projectile may pierce several targets, but one accepted target impact is delivered once.
                    String claim = SHOT + "_" + target.getUniqueId();
                    if (projectile.hasMetadata(claim)) return;
                    projectile.setMetadata(claim, new FixedMetadataValue(plugin, true));
                    try { dispatch(plugin, EnchantmentValues.copy(source), PROJECTILE_HIT, target, projectile.getUniqueId() + "/" + target.getUniqueId()); }
                    catch (RuntimeException invalid) { warn(player, invalid); }
                    return;
                }
            }
        }
    }

    private static Player damageActor(EntityDamageByEntityEvent event) {
        if (event.getDamager() instanceof Player player) return player;
        if (event.getDamager() instanceof Projectile projectile && projectile.getShooter() instanceof Player player)
            return player;
        return null;
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void damaged(EntityDamageEvent event) {
        if (event.getClass() != EntityDamageEvent.class && event.getClass() != EntityDamageByEntityEvent.class
                && event.getClass() != EntityDamageByBlockEvent.class) return;
        if (event.getFinalDamage() <= 0 || !(event.getEntity() instanceof Player player) || !elected()) return;
        var inventory = player.getInventory();
        for (var slot : EnchantmentDefinition.Slot.values()) {
            int index = switch (slot) {
                case MAINHAND -> inventory.getHeldItemSlot(); case OFFHAND -> 40;
                case HEAD -> 39; case CHEST -> 38; case LEGS -> 37; case FEET -> 36;
            };
            fire(player, inventory.getItem(index), slot, index, TAKE_DAMAGE, null);
        }
        // Sets also see who hit them, so a bonus can answer the attacker.
        dispatchSets(plugin, player, TAKE_DAMAGE, attacker(event, player), () -> UUID.randomUUID().toString(), Map.of());
    }

    /** The living thing behind a hit on the player: the one that struck or shot, never the player. */
    private static LivingEntity attacker(EntityDamageEvent event, Player player) {
        LivingEntity attacker = null;
        if (event instanceof EntityDamageByEntityEvent byEntity) {
            if (byEntity.getDamager() instanceof LivingEntity living) attacker = living;
            else if (byEntity.getDamager() instanceof Projectile projectile
                    && projectile.getShooter() instanceof LivingEntity shooter) attacker = shooter;
        }
        return attacker == player ? null : attacker;
    }

    /**
     * {@link #BEFORE_TAKE_DAMAGE}: the held and worn items answer the hit in slot order, then the complete sets.
     * Each sees the hit as the ones before it left it. At HIGHEST the damage other plugins set is in, and nothing
     * that only watches (MONITOR, where {@link #damaged} runs) has seen the hit yet.
     */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void beforeDamage(EntityDamageEvent event) {
        if (event.getClass() != EntityDamageEvent.class && event.getClass() != EntityDamageByEntityEvent.class
                && event.getClass() != EntityDamageByBlockEvent.class) return;
        if (event.getFinalDamage() <= 0 || !(event.getEntity() instanceof Player player) || !elected()) return;
        LivingEntity attacker = attacker(event, player);
        // An attacker that is gone would make the provider refuse the input, and the script could not answer the hit.
        if (attacker != null && (!attacker.isValid() || attacker.isDead() || attacker.getWorld() != player.getWorld()))
            attacker = null;
        Hit hit = new Hit(event, player);
        InputFacts inputFacts = new InputFacts(player);
        for (var slot : EnchantmentDefinition.Slot.values()) {
            if (hit.over()) return;
            int index = inventoryIndex(player, slot);
            ItemStack item = player.getInventory().getItem(index);
            if (!mayCarryEnchantments(item)) continue;
            try {
                UUID id = UUID.randomUUID();
                dispatch(plugin, capture(player, item, slot, index, null, "", id, inputFacts), BEFORE_TAKE_DAMAGE,
                        attacker, id.toString(), false, hit);
            } catch (RuntimeException invalid) { warn(player, invalid); }
        }
        if (!hit.over())
            dispatchSets(plugin, player, BEFORE_TAKE_DAMAGE, attacker, () -> UUID.randomUUID().toString(), Map.of(), hit);
    }

    /** A hit on its way to a player, as the scripts of {@link #BEFORE_TAKE_DAMAGE} are told it and answer it. */
    private static final class Hit {
        private final EntityDamageEvent event;
        private final Player player;

        private Hit(EntityDamageEvent event, Player player) {
            this.event = event;
            this.player = player;
        }

        /** Whether a script cancelled the hit, so no other is asked. */
        private boolean over() { return event.isCancelled(); }

        /** The health the hit takes as it stands, the health the player has, and what caused it. */
        private Map<String, Object> facts() {
            return Map.of("amount", Math.max(0, event.getFinalDamage()), "health", player.getHealth(),
                    "cause", event.getCause().name().toLowerCase(Locale.ROOT));
        }

        private void answer(EnchantmentActions.Action action) {
            if (action.cancelledInput()) {
                event.setCancelled(true);
                return;
            }
            Double damage = action.damageOverride();
            if (damage != null) setFinalDamage(damage);
        }

        /**
         * Makes the hit take exactly this much health. The reductions the server and other plugins worked out
         * (armor, resistance, absorption) stay as they are; the base damage moves by the difference.
         */
        @SuppressWarnings({"deprecation", "removal"}) // Nothing but the damage modifiers sets a hit's final amount.
        private void setFinalDamage(double amount) {
            double base = event.getDamage(EntityDamageEvent.DamageModifier.BASE) + amount - event.getFinalDamage();
            event.setDamage(EntityDamageEvent.DamageModifier.BASE, Math.max(0, base));
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void interact(PlayerInteractEvent event) {
        // Bukkit denies the absent block side of ordinary air interactions. Both sides denied
        // is the same explicit protection/cancellation rule used by the existing FMM input owner.
        if (event.getHand() == null || (event.useItemInHand() == Event.Result.DENY
                && event.useInteractedBlock() == Event.Result.DENY)) return;
        if (event.getAction() == org.bukkit.event.block.Action.PHYSICAL || !elected()) return;
        boolean right = event.getAction() == org.bukkit.event.block.Action.RIGHT_CLICK_AIR
                || event.getAction() == org.bukkit.event.block.Action.RIGHT_CLICK_BLOCK;
        Player player = event.getPlayer();
        ScriptHook hook = right ? (player.isSneaking() ? SHIFT_RIGHT_CLICK : RIGHT_CLICK)
                : (player.isSneaking() ? SHIFT_LEFT_CLICK : LEFT_CLICK);
        boolean cancelled = fire(player, event.getItem(), slot(event.getHand()), inventorySlot(player, event.getHand()), hook, null);
        // Worn sets are not tied to a hand; answer the main-hand event only, so one click runs them once.
        if (event.getHand() == EquipmentSlot.HAND)
            cancelled |= dispatchSets(plugin, player, hook, null, () -> UUID.randomUUID().toString(), Map.of());
        if (emptyHandClick(event)) {
            // The client sends nothing for an empty hand right-clicking the air, so a swing stands in for it.
            for (var slot : ARMOR)
                cancelled |= fire(player, player.getInventory().getItem(inventoryIndex(player, slot)), slot,
                        inventoryIndex(player, slot), EMPTY_HAND_CLICK, null);
            cancelled |= dispatchSets(plugin, player, EMPTY_HAND_CLICK, null, () -> UUID.randomUUID().toString(), Map.of());
        }
        if (cancelled) {
            event.setUseItemInHand(Event.Result.DENY);
            event.setUseInteractedBlock(Event.Result.DENY);
        }
    }

    static final List<EnchantmentDefinition.Slot> ARMOR = List.of(EnchantmentDefinition.Slot.HEAD,
            EnchantmentDefinition.Slot.CHEST, EnchantmentDefinition.Slot.LEGS, EnchantmentDefinition.Slot.FEET);

    /**
     * An empty main hand swinging at nothing (Spigot reports left-click air only when the swing hits no block or
     * mob), or right-clicking a block that does nothing when clicked, so doors and chests still just open.
     */
    private static boolean emptyHandClick(PlayerInteractEvent event) {
        if (event.getHand() != EquipmentSlot.HAND || event.getItem() != null
                || !event.getPlayer().getInventory().getItemInMainHand().getType().isAir()) return false;
        if (event.getAction() == org.bukkit.event.block.Action.LEFT_CLICK_AIR) return true;
        return event.getAction() == org.bukkit.event.block.Action.RIGHT_CLICK_BLOCK && event.getClickedBlock() != null
                && !event.getClickedBlock().getType().isInteractable();
    }

    @EventHandler public void quit(PlayerQuitEvent event) {
        String prefix = event.getPlayer().getUniqueId() + "|";
        warned.removeIf(key -> key.startsWith(prefix));
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void chat(AsyncPlayerChatEvent event) {
        UUID actorId = event.getPlayer().getUniqueId();
        String message = event.getMessage();
        // Only immutable input crosses the asynchronous boundary. Election, inventory and Lua
        // belong to the server thread, including synchronous player.chat invocations.
        org.bukkit.Bukkit.getScheduler().runTask(plugin, () -> {
            Player actor = org.bukkit.Bukkit.getPlayer(actorId);
            if (actor == null || !actor.isOnline() || actor.isDead() || !elected()) return;
            for (var slot : EnchantmentDefinition.Slot.values()) {
                int index = switch (slot) {
                    case MAINHAND -> actor.getInventory().getHeldItemSlot(); case OFFHAND -> 40;
                    case HEAD -> 39; case CHEST -> 38; case LEGS -> 37; case FEET -> 36;
                };
                try {
                    UUID id = UUID.randomUUID();
                    var captured = capture(actor, actor.getInventory().getItem(index), slot, index, null, "", id);
                    if (captured.isEmpty()) continue;
                    Map<String, Object> source = new LinkedHashMap<>(captured);
                    @SuppressWarnings("unchecked") var original = (Map<String, Object>) captured.get("facts");
                    Map<String, Object> facts = new LinkedHashMap<>(original);
                    facts.put("message", message);
                    source.put("facts", facts);
                    dispatch(plugin, source, CHAT, null, id.toString());
                } catch (RuntimeException invalid) { warn(actor, invalid); }
            }
            dispatchSets(plugin, actor, CHAT, null, () -> UUID.randomUUID().toString(), Map.of("message", message));
        });
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void mine(org.bukkit.event.block.BlockBreakEvent event) {
        if (event.getClass() != org.bukkit.event.block.BlockBreakEvent.class || !elected()) return;
        Player actor = event.getPlayer();
        var block = event.getBlock();
        Map<String, Object> blockFacts = Map.of("block", Map.of("x", block.getX(), "y", block.getY(), "z", block.getZ(),
                        "material", block.getType().name().toLowerCase(Locale.ROOT)),
                "drop_items", event.isDropItems(), "sneaking", actor.isSneaking());
        try {
            UUID id = UUID.randomUUID();
            var captured = capture(actor, actor.getInventory().getItemInMainHand(), EnchantmentDefinition.Slot.MAINHAND,
                    actor.getInventory().getHeldItemSlot(), null, "", id);
            if (!captured.isEmpty()) {
                Map<String, Object> source = new LinkedHashMap<>(captured);
                @SuppressWarnings("unchecked") Map<String, Object> originalFacts = (Map<String, Object>) captured.get("facts");
                Map<String, Object> facts = new LinkedHashMap<>(originalFacts);
                facts.putAll(blockFacts);
                source.put("facts", facts);
                dispatch(plugin, source, BREAK_BLOCK, null, id.toString());
            }
        } catch (RuntimeException invalid) { warn(actor, invalid); }
        dispatchSets(plugin, actor, BREAK_BLOCK, null, () -> UUID.randomUUID().toString(), blockFacts);
    }

    private boolean fire(Player actor, ItemStack item, EnchantmentDefinition.Slot slot, int index, ScriptHook hook, LivingEntity target) {
        // Empty and plain slots capture nothing; skip the random attack id that capture would discard.
        if (!mayCarryEnchantments(item)) return false;
        try {
            UUID id = UUID.randomUUID();
            return dispatch(plugin, capture(actor, item, slot, index, null, "", id), hook, target, id.toString());
        } catch (RuntimeException invalid) { warn(actor, invalid); }
        return false;
    }
    private void warn(Player player, RuntimeException failure) {
        if (warned.add(player.getUniqueId() + "|" + failure.getMessage()))
            plugin.getLogger().warning("Enchantment input rejected for " + player.getName() + ": " + failure.getMessage());
    }
    private static EnchantmentDefinition.Slot slot(EquipmentSlot hand) {
        return hand == EquipmentSlot.HAND ? EnchantmentDefinition.Slot.MAINHAND : EnchantmentDefinition.Slot.OFFHAND;
    }
    private static int inventorySlot(Player player, EquipmentSlot hand) {
        return hand == EquipmentSlot.HAND ? player.getInventory().getHeldItemSlot() : 40;
    }
}
