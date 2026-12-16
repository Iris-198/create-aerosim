// SPDX-License-Identifier: MPL-2.0

package aerocore.mod;

import java.util.*;
import net.minecraft.nbt.*;

/** Player-defined directory. Ordering and membership are independent of the physical wing list. */
public final class WingDirectory {
    public static final UUID ROOT = new UUID(0, 0);
    public static final int MAX_FOLDERS = 2048, MAX_WINGS = 8192;
    public record Folder(UUID id, UUID parent, String name) {}
    public record Row(UUID id, UUID parent, String name, boolean folder, boolean locked, boolean collapsed, int wingIndex) {}
    public record Visible(Row row, int depth) {}

    private final Map<UUID, Folder> folders = new LinkedHashMap<>();
    private final Map<UUID, UUID> wings = new HashMap<>();
    private final Set<UUID> folded = new HashSet<>();
    private final LinkedHashSet<UUID> order = new LinkedHashSet<>();
    private long revision;

    public long revision() { return revision; }

    private static String label(String text) {
        String name = text.strip();
        if (name.isEmpty() || name.length() > 32 || name.codePoints().anyMatch(c -> Character.isISOControl(c) || c == 167)) {
            throw new IllegalArgumentException("名称须为1–32字");
        }
        return name;
    }

    public UUID create(UUID parent, String name) {
        if (folders.size() >= MAX_FOLDERS) throw new IllegalArgumentException("目录数量已达2048");
        target(parent);
        UUID id = UUID.randomUUID();
        folders.put(id, new Folder(id, parent, label(name)));
        revision++;
        return id;
    }

    private void target(UUID id) {
        if (!ROOT.equals(id) && !folders.containsKey(id)) throw new IllegalArgumentException("目标必须是文件夹或根目录");
    }

    void createPlannerGroup(UUID parent, String name) {
        target(parent);
        if (!ROOT.equals(parent) && !ROOT.equals(folders.get(parent).parent)) {
            throw new IllegalArgumentException("可在根目录或一级组下添加组");
        }
        create(parent, name);
    }

    public void rename(UUID id, String name) {
        var folder = folders.get(id);
        if (folder == null) throw new IllegalArgumentException("请选择文件夹");
        String next = label(name);
        if (next.equals(folder.name)) return;
        folders.put(id, new Folder(id, folder.parent, next));
        revision++;
    }

    public void move(UUID id, UUID parent, Set<UUID> active, Map<UUID, UUID> locked) {
        setParent(id, parent, active, locked);
        order.remove(id);
        revision++;
    }

    void append(UUID id, UUID parent, List<PlannerPayloads.WingRow> active, Map<UUID, UUID> locked) {
        target(parent);
        if (id.equals(parent)) return;
        var rows = rows(active, locked);
        for (int i = rows.size() - 1; i >= 0; i--) {
            var sibling = rows.get(i);
            if (!sibling.parent.equals(parent) || sibling.locked) continue;
            if (!sibling.id.equals(id)) place(id, sibling.id, true, active, locked);
            if (folded.remove(parent)) revision++;
            return;
        }
        move(id, parent, active.stream().map(PlannerPayloads.WingRow::id).collect(java.util.stream.Collectors.toSet()), locked);
        if (folded.remove(parent)) revision++;
    }

    private void setParent(UUID id, UUID parent, Set<UUID> active, Map<UUID, UUID> locked) {
        target(parent);
        if (locked.containsKey(id)) throw new IllegalArgumentException("控制面固定在对应主翼下，请移动主翼");
        var folder = folders.get(id);
        if (folder != null) {
            for (UUID cursor = parent; !ROOT.equals(cursor); cursor = folders.get(cursor).parent) {
                if (id.equals(cursor)) throw new IllegalArgumentException("不能移动到自身或后代文件夹");
            }
            folders.put(id, new Folder(id, parent, folder.name));
        } else {
            if (!active.contains(id)) throw new IllegalArgumentException("翼面已变化");
            if (!ROOT.equals(parent) && wings.size() >= MAX_WINGS && !wings.containsKey(id)) {
                throw new IllegalArgumentException("翼面目录记录超限");
            }
            if (ROOT.equals(parent)) wings.remove(id);
            else wings.put(id, parent);
        }
    }

    void place(UUID id, UUID anchor, boolean after, List<PlannerPayloads.WingRow> active, Map<UUID, UUID> locked) {
        if (id.equals(anchor)) return;
        List<Row> current = rows(active, locked);
        var reference = current.stream().filter(row -> row.id.equals(anchor) && !row.locked).findFirst()
            .orElseThrow(() -> new IllegalArgumentException("目标目录项已变化"));
        var original = current.stream().filter(row -> row.parent.equals(reference.parent) && !row.locked).map(Row::id).toList();
        var siblings = new ArrayList<>(original);
        siblings.remove(id);
        siblings.add(siblings.indexOf(anchor) + (after ? 1 : 0), id);
        if (siblings.equals(original)) return;
        setParent(id, reference.parent, active.stream().map(PlannerPayloads.WingRow::id).collect(java.util.stream.Collectors.toSet()), locked);
        var currentIds = new HashSet<UUID>();
        current.forEach(row -> currentIds.add(row.id));
        order.retainAll(currentIds);
        order.removeAll(siblings);
        order.addAll(siblings);
        revision++;
    }

    /** Removing a group promotes its children and preserves the physical wings. */
    public void remove(UUID id) {
        var folder = folders.remove(id);
        if (folder == null) throw new IllegalArgumentException("只能删除文件夹");
        folders.replaceAll((key, child) -> child.parent.equals(id) ? new Folder(child.id, folder.parent, child.name) : child);
        wings.replaceAll((key, parent) -> parent.equals(id) ? folder.parent : parent);
        folded.remove(id);
        order.remove(id);
        revision++;
    }

    public void toggle(UUID id, Set<UUID> active) {
        if (!folders.containsKey(id) && !active.contains(id)) throw new IllegalArgumentException("目录项已变化");
        if (!folded.remove(id)) folded.add(id);
        revision++;
    }

    public List<Row> rows(List<PlannerPayloads.WingRow> active, Map<UUID, UUID> locked) {
        var remaining = new LinkedHashMap<UUID, Row>();
        for (var f : folders.values()) remaining.put(f.id, new Row(f.id, f.parent, f.name, true, false, folded.contains(f.id), -1));
        var ids = new HashSet<UUID>();
        active.forEach(wing -> ids.add(wing.id()));
        for (int i = 0; i < active.size(); i++) {
            var wing = active.get(i);
            UUID parent = locked.get(wing.id());
            boolean fixed = parent != null && ids.contains(parent) && !parent.equals(wing.id());
            if (!fixed) {
                parent = wings.getOrDefault(wing.id(), ROOT);
                if (!folders.containsKey(parent)) parent = ROOT;
            }
            remaining.put(wing.id(), new Row(wing.id(), parent, wing.name(), false, fixed, folded.contains(wing.id()), i));
        }
        var result = new ArrayList<Row>(remaining.size());
        for (UUID id : order) {
            var row = remaining.remove(id);
            if (row != null) result.add(row);
        }
        result.addAll(remaining.values());
        return List.copyOf(result);
    }

    public static List<Visible> visible(List<Row> rows, boolean expandAll) {
        var children = new HashMap<UUID, List<Row>>();
        for (var row : rows) children.computeIfAbsent(row.parent, key -> new ArrayList<>()).add(row);
        var result = new ArrayList<Visible>();
        var stack = new ArrayDeque<Visible>();
        pushChildren(stack, children.getOrDefault(ROOT, List.of()), 0);
        var seen = new HashSet<UUID>();
        while (!stack.isEmpty()) {
            var item = stack.pop();
            if (!seen.add(item.row.id)) continue;
            result.add(item);
            if (expandAll || !item.row.collapsed) {
                pushChildren(stack, children.getOrDefault(item.row.id, List.of()), item.depth + 1);
            }
        }
        return result;
    }

    private static void pushChildren(ArrayDeque<Visible> stack, List<Row> children, int depth) {
        for (int i = children.size() - 1; i >= 0; i--) stack.push(new Visible(children.get(i), depth));
    }

    public CompoundTag save() {
        var tag = new CompoundTag();
        var list = new ListTag();
        for (var folder : folders.values()) {
            var entry = address(folder.id, folder.parent);
            entry.putString("Name", folder.name);
            list.add(entry);
        }
        tag.put("Folders", list);
        list = new ListTag();
        for (var entry : new TreeMap<>(wings).entrySet()) list.add(address(entry.getKey(), entry.getValue()));
        tag.put("Wings", list);
        tag.put("Folded", writeIds(new TreeSet<>(folded)));
        if (!order.isEmpty()) tag.put("Order", writeIds(order));
        return tag;
    }

    private static CompoundTag address(UUID id, UUID parent) {
        var entry = new CompoundTag();
        entry.putUUID("Id", id);
        entry.putUUID("Parent", parent);
        return entry;
    }

    private static ListTag writeIds(Collection<UUID> ids) {
        var list = new ListTag();
        for (UUID id : ids) {
            var entry = new CompoundTag();
            entry.putUUID("Id", id);
            list.add(entry);
        }
        return list;
    }

    private static void readIds(ListTag list, Set<UUID> ids) {
        for (int i = 0; i < list.size() && ids.size() < MAX_FOLDERS + MAX_WINGS; i++) {
            var entry = list.getCompound(i);
            if (entry.hasUUID("Id") && !ROOT.equals(entry.getUUID("Id"))) ids.add(entry.getUUID("Id"));
        }
    }

    void restoreEdit(CompoundTag tag) {
        // Collapse is navigation. Preserve the live state of groups that survive the edit.
        var existing = new HashSet<>(folders.keySet());
        var collapsed = new HashSet<>(folded);
        load(tag);
        folded.removeIf(id -> existing.contains(id) || !folders.containsKey(id));
        for (UUID id : collapsed) if (folders.containsKey(id) || !existing.contains(id)) folded.add(id);
    }

    public void load(CompoundTag tag) {
        folders.clear();
        wings.clear();
        folded.clear();
        order.clear();
        var list = tag.getList("Folders", Tag.TAG_COMPOUND);
        for (int i = 0; i < list.size() && folders.size() < MAX_FOLDERS; i++) {
            var entry = list.getCompound(i);
            if (!entry.hasUUID("Id") || !entry.hasUUID("Parent")) continue;
            try {
                UUID id = entry.getUUID("Id");
                if (!ROOT.equals(id)) folders.put(id, new Folder(id, entry.getUUID("Parent"), label(entry.getString("Name"))));
            } catch (IllegalArgumentException ignored) { }
        }
        for (var folder : new ArrayList<>(folders.values())) {
            var seen = new HashSet<UUID>();
            seen.add(folder.id);
            for (UUID cursor = folder.parent; !ROOT.equals(cursor); cursor = folders.get(cursor).parent) {
                if (!folders.containsKey(cursor) || !seen.add(cursor)) {
                    folders.put(folder.id, new Folder(folder.id, ROOT, folder.name));
                    break;
                }
            }
        }
        list = tag.getList("Wings", Tag.TAG_COMPOUND);
        for (int i = 0; i < list.size() && wings.size() < MAX_WINGS; i++) {
            var entry = list.getCompound(i);
            if (!entry.hasUUID("Id") || !entry.hasUUID("Parent")) continue;
            UUID parent = entry.getUUID("Parent");
            if (ROOT.equals(parent) || folders.containsKey(parent)) wings.put(entry.getUUID("Id"), parent);
        }
        readIds(tag.getList("Folded", Tag.TAG_COMPOUND), folded);
        readIds(tag.getList("Order", Tag.TAG_COMPOUND), order);
        revision++;
    }
}
