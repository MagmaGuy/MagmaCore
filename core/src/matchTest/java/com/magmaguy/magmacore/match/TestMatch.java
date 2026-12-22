package com.magmaguy.magmacore.match;

import org.bukkit.Location;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;

/** Records hook calls as "hook:detail" strings. Fields let tests steer hooks. */
class TestMatch extends Match {
    final List<String> hooks = new ArrayList<>();
    Function<MatchPlayer, Location> entry;
    Function<MatchPlayer, Location> exit;
    boolean refuseReservation;
    // A RuntimeException or an Error, such as the NoSuchMethodError an incompatible jar causes.
    Throwable throwOnStart;
    RuntimeException throwOnLeave;
    Boolean participantDuringOnLeave;
    Set<UUID> rosterDuringOnLeave;
    boolean declineAutomaticEnds;
    boolean refuseAll;
    Location startOverride;
    String permissionOverride;
    Location spectatorSpot;

    TestMatch(MatchSettings settings) {
        super(settings);
    }

    @Override
    protected Location entryDestination(MatchPlayer player) {
        return entry == null ? super.entryDestination(player) : entry.apply(player);
    }

    @Override
    protected Location exitDestination(MatchPlayer player) {
        return exit == null ? super.exitDestination(player) : exit.apply(player);
    }

    @Override
    protected Location startDestination() {
        return startOverride == null ? super.startDestination() : startOverride;
    }

    @Override
    protected Location spectatorDestination(MatchPlayer player) {
        return spectatorSpot == null ? super.spectatorDestination(player) : spectatorSpot;
    }

    @Override
    protected String requiredPermission() {
        return permissionOverride == null ? super.requiredPermission() : permissionOverride;
    }

    @Override
    protected void onAdmissionRolledBack(MatchPlayer player) {
        hooks.add("rolledBack:" + player.getPlayer().getName());
    }

    @Override
    protected boolean acceptsPlayers() {
        return !refuseAll;
    }

    @Override
    protected void onSpectating(MatchPlayer player) {
        hooks.add("onSpectating:" + player.getPlayer().getName());
    }

    @Override
    protected void onRevive(MatchPlayer player) {
        hooks.add("onRevive:" + player.getPlayer().getName());
    }

    boolean releaseBanner(Player dead, boolean revive) {
        return releaseReviveBanner(dead, revive);
    }

    void reportDeath(Player player) {
        handleDeath(player);
    }

    @Override
    protected boolean reserveAdmission() {
        hooks.add("reserveAdmission");
        return !refuseReservation;
    }

    @Override
    protected void abortAdmission() {
        hooks.add("abortAdmission");
    }

    @Override
    protected void onJoin(MatchPlayer player) {
        hooks.add("onJoin:" + player.getPlayer().getName());
    }

    @Override
    protected void onStart() {
        hooks.add("onStart");
        if (throwOnStart instanceof RuntimeException failure) throw failure;
        if (throwOnStart instanceof Error failure) throw failure;
    }

    @Override
    protected void onDeath(MatchPlayer player) {
        hooks.add("onDeath:" + player.getPlayer().getName());
    }

    @Override
    protected void onLeave(MatchPlayer player, LeaveReason reason) {
        hooks.add("onLeave:" + player.getPlayer().getName() + ":" + reason);
        participantDuringOnLeave = getMatchPlayer(player.getPlayer()) != null;
        rosterDuringOnLeave = getStartingRoster();
        if (throwOnLeave != null) throw throwOnLeave;
    }

    @Override
    protected void onEnd(MatchOutcome outcome) {
        hooks.add("onEnd:" + outcome);
    }

    @Override
    protected void onDestroy() {
        hooks.add("onDestroy");
    }

    @Override
    protected void onReset() {
        hooks.add("onReset");
    }

    @Override
    protected void requestEnd(MatchOutcome outcome) {
        hooks.add("requestEnd:" + outcome);
        if (!declineAutomaticEnds) super.requestEnd(outcome);
    }

    MatchPlayer participant(Player player) {
        return getMatchPlayer(player);
    }
}
