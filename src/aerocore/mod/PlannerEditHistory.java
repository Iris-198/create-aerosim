// SPDX-License-Identifier: MPL-2.0

package aerocore.mod;

import java.util.ArrayDeque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.WeakHashMap;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.entity.player.Player;

/** Server-side history for the player's current assembly, including edits made in world selection. */
final class PlannerEditHistory {
    private static final int LIMIT = 32;
    private static final int ASSEMBLY_LIMIT = 8;
    private static final Map<Player, LinkedHashMap<AeroRegistry.ShipAero, PlannerEditHistory>> PLAYERS = new WeakHashMap<>();

    private final AeroRegistry.ShipAero root;
    private final ArrayDeque<Change> undo = new ArrayDeque<>(), redo = new ArrayDeque<>();
    private ColdState pending;
    private long pendingFitEpoch;

    private PlannerEditHistory(AeroRegistry.ShipAero root) {
        this.root = root;
    }

    static PlannerEditHistory of(Player player, AeroRegistry.ShipAero ship) {
        var root = ship.managedBy == null ? ship : AeroRegistry.peek(ship.managedBy);
        if (root == null) root = ship;
        for (var histories : PLAYERS.values()) {
            var history = histories.get(root);
            if (history != null) history.settle();
        }
        var histories = PLAYERS.computeIfAbsent(player, key -> new LinkedHashMap<>(4, .75f, true));
        var history = histories.computeIfAbsent(root, PlannerEditHistory::new);
        if (histories.size() > ASSEMBLY_LIMIT) histories.pollFirstEntry();
        return history;
    }

    static PlannerEditHistory current(Player player, AeroRegistry.ShipAero root) {
        var histories = PLAYERS.get(player);
        var history = histories == null ? null : histories.get(root);
        if (history == null) return null;
        history.settle();
        return history;
    }

    interface State {
        boolean matches();
        void restore();
    }

    private record Change(State before, State after) {}

    void add(State before, State after) {
        if (before.equals(after)) return;
        redo.clear();
        if (undo.size() == LIMIT) undo.removeFirst();
        undo.addLast(new Change(before, after));
    }

    boolean available(boolean forward) {
        return pending == null && !root.rebuildPending && !(forward ? redo : undo).isEmpty();
    }

    boolean replay(boolean forward) {
        if (!available(forward)) return false;
        var source = forward ? redo : undo;
        var destination = forward ? undo : redo;
        var edit = source.getLast();
        State expected = forward ? edit.before : edit.after;
        State target = forward ? edit.after : edit.before;
        if (!expected.matches()) {
            undo.clear();
            redo.clear();
            return false;
        }
        target.restore();
        root.controller.setChanged();
        source.removeLast();
        destination.addLast(edit);
        if (target instanceof ColdState cold) refit(cold);
        return true;
    }

    private void refit(ColdState target) {
        pending = target;
        AeroEvents.scheduleRebuild(root);
        pendingFitEpoch = root.fitEpoch;
    }

    void addRefit(ColdState before) {
        var after = new ColdState(before.bodies());
        if (before.sameSettings(after)) return;
        add(before, after);
        refit(after);
    }

    private void settle() {
        if (pending == null || root.rebuildPending || pending.bodies().stream().anyMatch(body -> body.rebuildPending)) return;
        if (pendingFitEpoch == root.fitEpoch && pending.sameStructure()) pending.capture();
        pending = null;
    }

    record DirectoryState(WingDirectory directory, CompoundTag content) implements State {
        DirectoryState(WingDirectory directory) { this(directory, directory.save()); }
        private static CompoundTag structure(CompoundTag tag) {
            var copy = tag.copy();
            copy.remove("Folded");
            return copy;
        }
        @Override public boolean matches() {
            return structure(content).equals(structure(directory.save()));
        }
        @Override public void restore() {
            directory.restoreEdit(content);
        }
    }

    record WingState(AeroRegistry.ShipAero body, SailWing wing, CompoundTag settings) implements State {
        WingState(AeroRegistry.ShipAero body, SailWing wing) { this(body, wing, body.settings().editorState(wing)); }

        private SailWing live() {
            if (body.rebuildPending || body.subLevel == null || AeroRegistry.peek(body.subLevel.getUniqueId()) != body) return null;
            return body.wings.stream().filter(w -> w.id().equals(wing.id())).findFirst().orElse(null);
        }

        @Override public boolean matches() {
            var current = live();
            return current != null && current.contraption() == wing.contraption() && current.positions().equals(wing.positions())
                && Objects.equals(settings, body.settings().editorState(current));
        }

        @Override public void restore() {
            var current = live();
            var updated = new java.util.ArrayList<>(body.wings);
            updated.set(updated.indexOf(current), wing);
            synchronized (body) {
                body.settings().restoreEditorState(wing, settings);
                body.definitionEpoch++;
                body.wings = List.copyOf(updated);
                body.clearPhysics(null);
            }
            WingRelations.prepare(body);
            WingFitDisplay.refresh(body);
        }
    }

    /** Topology and material edits restore every touched body together, then rebuild their assembly. */
    static final class ColdState implements State {
        private record Part(AeroRegistry.ShipAero body, Object controller, java.util.UUID root,
                            Object blocks, Object contraptions, CompoundTag settings) {
            Part(AeroRegistry.ShipAero body) {
                this(body, body.controller, body.managedBy, body.blocks, body.allContraptions, content(body));
            }

            boolean sameStructure() {
                return body.subLevel != null && AeroRegistry.peek(body.subLevel.getUniqueId()) == body && controller == body.controller
                    && Objects.equals(root, body.managedBy) && Objects.equals(blocks, body.blocks)
                    && Objects.equals(contraptions, body.allContraptions);
            }
        }

        private final List<AeroRegistry.ShipAero> bodies;
        private List<Part> parts;

        ColdState(java.util.Collection<AeroRegistry.ShipAero> bodies) {
            this.bodies = List.copyOf(bodies);
            capture();
        }

        private static CompoundTag content(AeroRegistry.ShipAero body) {
            var tag = body.settings().save();
            tag.remove("Revision");
            return tag;
        }

        List<AeroRegistry.ShipAero> bodies() { return bodies; }
        boolean sameStructure() { return parts.stream().allMatch(Part::sameStructure); }
        boolean sameSettings(ColdState other) { return parts.equals(other.parts); }
        void capture() { parts = bodies.stream().map(Part::new).toList(); }

        @Override public boolean matches() {
            return sameStructure() && parts.stream().allMatch(part -> part.settings.equals(content(part.body)));
        }

        @Override public void restore() {
            for (var part : parts) {
                var state = part.settings.copy();
                state.putLong("Revision", part.body.settings().revision() + 1);
                part.body.settings().load(state);
            }
        }
    }
}
