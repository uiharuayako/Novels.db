package dev.novelsdb.android;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * Local-only multi-level folder grouping for the bookshelf.
 * Stored in shelf_groups.json; never touches Library files or server folder metadata.
 */
final class ShelfGroups {
    record Group(String id, String name, String parentId, long createdAt) {}
    record TreeOption(String id, String name, int depth) {}
    record Crumb(String id, String name) {}
    record PreviewTile(String kind, String title, String format) {}

    private final File file;
    private final Map<String, Group> groups = new LinkedHashMap<>();
    private final Map<String, String> assignments = new LinkedHashMap<>();
    private final Set<String> pinned = new LinkedHashSet<>();
    private String sortMode = "recent";

    ShelfGroups(Context context) {
        this.file = new File(context.getFilesDir(), "shelf_groups.json");
        load();
    }

    private static String normalizeId(String id) {
        return id == null || id.isEmpty() ? null : id;
    }

    private synchronized void load() {
        groups.clear();
        assignments.clear();
        pinned.clear();
        sortMode = "recent";
        if (!file.isFile()) return;
        try {
            byte[] bytes = Files.readAllBytes(file.toPath());
            JSONObject root = new JSONObject(new String(bytes, StandardCharsets.UTF_8));
            String mode = root.optString("sortMode", "recent");
            if ("name".equals(mode) || "recent".equals(mode)) sortMode = mode;

            JSONArray groupList = root.optJSONArray("groups");
            if (groupList != null) {
                for (int i = 0; i < groupList.length(); i++) {
                    JSONObject obj = groupList.optJSONObject(i);
                    if (obj == null) continue;
                    String id = obj.optString("id", "").trim();
                    String name = obj.optString("name", "").trim();
                    if (id.isEmpty() || name.isEmpty()) continue;
                    String parentId = normalizeId(obj.optString("parentId", ""));
                    long createdAt = obj.optLong("createdAt", 0L);
                    groups.put(id, new Group(id, name, parentId, createdAt));
                }
            }
            // Repair invalid or cyclic parent references safely.
            for (String id : new ArrayList<>(groups.keySet())) {
                Group g = groups.get(id);
                if (g.parentId() != null && (!groups.containsKey(g.parentId()) || isDescendant(g.parentId(), id))) {
                    groups.put(id, new Group(g.id(), g.name(), null, g.createdAt()));
                }
            }

            JSONObject assignObj = root.optJSONObject("assignments");
            if (assignObj != null) {
                Iterator<String> keys = assignObj.keys();
                while (keys.hasNext()) {
                    String itemKey = keys.next();
                    String gid = normalizeId(assignObj.optString(itemKey, ""));
                    if (gid != null && groups.containsKey(gid)) {
                        assignments.put(itemKey, gid);
                    }
                }
            }

            JSONArray pinList = root.optJSONArray("pinned");
            if (pinList != null) {
                for (int i = 0; i < pinList.length(); i++) {
                    String key = pinList.optString(i, "");
                    if (!key.isEmpty()) pinned.add(key);
                }
            }
        } catch (IOException | JSONException ignored) { }
    }

    private void save() {
        try {
            JSONObject root = new JSONObject();
            root.put("sortMode", sortMode);
            JSONArray groupList = new JSONArray();
            for (Group g : groups.values()) {
                JSONObject obj = new JSONObject();
                obj.put("id", g.id());
                obj.put("name", g.name());
                if (g.parentId() != null) obj.put("parentId", g.parentId());
                obj.put("createdAt", g.createdAt());
                groupList.put(obj);
            }
            root.put("groups", groupList);

            JSONObject assignObj = new JSONObject();
            for (Map.Entry<String, String> entry : assignments.entrySet()) {
                if (groups.containsKey(entry.getValue())) {
                    assignObj.put(entry.getKey(), entry.getValue());
                }
            }
            root.put("assignments", assignObj);

            JSONArray pinList = new JSONArray();
            for (String key : pinned) pinList.put(key);
            root.put("pinned", pinList);

            File parent = file.getParentFile();
            if (parent != null && !parent.exists()) Files.createDirectories(parent.toPath());
            File staging = new File(parent, "shelf_groups.json.part");
            Files.write(staging.toPath(), root.toString().getBytes(StandardCharsets.UTF_8));
            Files.move(staging.toPath(), file.toPath(),
                StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException | JSONException ignored) { }
    }

    synchronized Group createGroup(String name, String parentId) {
        String trimmed = name == null ? "" : name.trim();
        if (trimmed.isEmpty()) return null;
        String normParent = normalizeId(parentId);
        if (normParent != null && !groups.containsKey(normParent)) normParent = null;
        String id = UUID.randomUUID().toString();
        Group created = new Group(id, trimmed, normParent, System.currentTimeMillis());
        groups.put(id, created);
        save();
        return created;
    }

    synchronized boolean renameGroup(String id, String newName) {
        Group current = groups.get(normalizeId(id));
        String trimmed = newName == null ? "" : newName.trim();
        if (current == null || trimmed.isEmpty()) return false;
        groups.put(current.id(), new Group(current.id(), trimmed, current.parentId(), current.createdAt()));
        save();
        return true;
    }

    synchronized boolean isDescendant(String candidateId, String ancestorId) {
        String cur = normalizeId(candidateId);
        String target = normalizeId(ancestorId);
        if (cur == null || target == null) return false;
        Set<String> visited = new HashSet<>();
        while (cur != null && visited.add(cur)) {
            if (cur.equals(target)) return true;
            Group g = groups.get(cur);
            cur = g == null ? null : g.parentId();
        }
        return false;
    }

    /**
     * Dissolve a local group without deleting any books: reparent direct child groups
     * and direct book assignments to the dissolved group's parent.
     */
    synchronized void deleteGroups(Collection<String> groupIds) {
        if (groupIds == null || groupIds.isEmpty()) return;
        boolean changed = false;
        for (String rawId : groupIds) {
            if (deleteGroupInternal(rawId)) changed = true;
        }
        if (changed) save();
    }

    private boolean deleteGroupInternal(String groupId) {
        String gid = normalizeId(groupId);
        Group removed = gid == null ? null : groups.remove(gid);
        if (removed == null) return false;
        String replacement = removed.parentId();
        for (Map.Entry<String, Group> entry : new ArrayList<>(groups.entrySet())) {
            Group child = entry.getValue();
            if (Objects.equals(child.parentId(), gid)) {
                groups.put(child.id(), new Group(child.id(), child.name(), replacement, child.createdAt()));
            }
        }
        for (Map.Entry<String, String> entry : new ArrayList<>(assignments.entrySet())) {
            if (gid.equals(entry.getValue())) {
                if (replacement == null) assignments.remove(entry.getKey());
                else assignments.put(entry.getKey(), replacement);
            }
        }
        pinned.remove("group:" + gid);
        return true;
    }

    synchronized void removeItems(Collection<String> itemKeys) {
        if (itemKeys == null || itemKeys.isEmpty()) return;
        boolean changed = false;
        for (String itemKey : itemKeys) {
            if (itemKey == null || itemKey.isEmpty()) continue;
            if (assignments.remove(itemKey) != null) changed = true;
            if (pinned.remove("item:" + itemKey)) changed = true;
        }
        if (changed) save();
    }

    synchronized void moveBatch(List<String> groupIds, List<String> itemKeys, String targetGroupId) {
        String target = normalizeId(targetGroupId);
        if (target != null && !groups.containsKey(target)) return;
        boolean changed = false;
        if (groupIds != null) {
            for (String rawGid : groupIds) {
                String gid = normalizeId(rawGid);
                if (gid == null || !groups.containsKey(gid)) continue;
                if (gid.equals(target) || (target != null && isDescendant(target, gid))) continue;
                Group g = groups.get(gid);
                if (!Objects.equals(g.parentId(), target)) {
                    groups.put(gid, new Group(g.id(), g.name(), target, g.createdAt()));
                    changed = true;
                }
            }
        }
        if (itemKeys != null) {
            for (String itemKey : itemKeys) {
                if (itemKey == null || itemKey.isEmpty()) continue;
                if (target == null) {
                    if (assignments.remove(itemKey) != null) changed = true;
                } else if (!target.equals(assignments.get(itemKey))) {
                    assignments.put(itemKey, target);
                    changed = true;
                }
            }
        }
        if (changed) save();
    }

    synchronized boolean togglePin(String entryKey) {
        if (entryKey == null || entryKey.isEmpty()) return false;
        boolean nowPinned = togglePinInternal(entryKey);
        save();
        return nowPinned;
    }

    synchronized void togglePinBatch(Collection<String> entryKeys) {
        if (entryKeys == null || entryKeys.isEmpty()) return;
        boolean changed = false;
        for (String entryKey : entryKeys) {
            if (entryKey != null && !entryKey.isEmpty()) {
                togglePinInternal(entryKey);
                changed = true;
            }
        }
        if (changed) save();
    }

    private boolean togglePinInternal(String entryKey) {
        if (pinned.contains(entryKey)) {
            pinned.remove(entryKey);
            return false;
        }
        pinned.add(entryKey);
        return true;
    }

    synchronized boolean isPinned(String entryKey) {
        return entryKey != null && pinned.contains(entryKey);
    }

    synchronized void setSortMode(String mode) {
        if (!"recent".equals(mode) && !"name".equals(mode)) return;
        if (!sortMode.equals(mode)) {
            sortMode = mode;
            save();
        }
    }

    synchronized String sortMode() {
        return sortMode;
    }

    synchronized String assignedGroup(String itemKey) {
        String gid = assignments.get(itemKey);
        return gid != null && groups.containsKey(gid) ? gid : null;
    }

    synchronized Group get(String groupId) {
        String gid = normalizeId(groupId);
        return gid == null ? null : groups.get(gid);
    }

    synchronized List<Group> childGroups(String parentId) {
        String pid = normalizeId(parentId);
        List<Group> children = new ArrayList<>();
        for (Group g : groups.values()) {
            if (Objects.equals(g.parentId(), pid)) children.add(g);
        }
        return children;
    }

    synchronized List<Crumb> breadcrumbs(String groupId) {
        List<Crumb> trail = new ArrayList<>();
        String cur = normalizeId(groupId);
        Set<String> visited = new HashSet<>();
        while (cur != null && visited.add(cur)) {
            Group g = groups.get(cur);
            if (g == null) break;
            trail.add(new Crumb(g.id(), g.name()));
            cur = g.parentId();
        }
        Collections.reverse(trail);
        List<Crumb> result = new ArrayList<>(trail.size() + 1);
        result.add(new Crumb("", "书架"));
        result.addAll(trail);
        return result;
    }

    synchronized List<TreeOption> treeOptions(Set<String> excludedSubtreeIds) {
        List<TreeOption> options = new ArrayList<>();
        options.add(new TreeOption(null, "书架根目录", 0));
        Set<String> excluded = excludedSubtreeIds == null ? Collections.emptySet() : excludedSubtreeIds;
        appendTreeOptions(null, 1, excluded, options, new HashSet<>());
        return options;
    }

    private void appendTreeOptions(String parentId, int depth, Set<String> excluded,
                                   List<TreeOption> out, Set<String> visited) {
        for (Group g : groups.values()) {
            if (!Objects.equals(g.parentId(), parentId)) continue;
            if (excluded.contains(g.id()) || !visited.add(g.id())) continue;
            out.add(new TreeOption(g.id(), g.name(), depth));
            appendTreeOptions(g.id(), depth + 1, excluded, out, visited);
        }
    }

    synchronized int countDirectSubgroups(String groupId) {
        String pid = normalizeId(groupId);
        int count = 0;
        for (Group g : groups.values()) {
            if (Objects.equals(g.parentId(), pid)) count++;
        }
        return count;
    }

    synchronized int countRecursiveItems(String groupId, Set<String> liveItemKeys) {
        String target = normalizeId(groupId);
        if (target == null || !groups.containsKey(target)) return 0;
        Set<String> subtree = collectSubtreeIds(target);
        int count = 0;
        for (String key : liveItemKeys) {
            String assigned = assignedGroup(key);
            if (assigned != null && subtree.contains(assigned)) count++;
        }
        return count;
    }

    private Set<String> collectSubtreeIds(String rootGroupId) {
        Set<String> ids = new LinkedHashSet<>();
        List<String> queue = new ArrayList<>();
        ids.add(rootGroupId);
        queue.add(rootGroupId);
        for (int i = 0; i < queue.size(); i++) {
            String cur = queue.get(i);
            for (Group g : groups.values()) {
                if (Objects.equals(g.parentId(), cur) && ids.add(g.id())) {
                    queue.add(g.id());
                }
            }
        }
        return ids;
    }

    synchronized List<String> directItemKeys(String groupId, Collection<String> liveItemKeys) {
        String target = normalizeId(groupId);
        List<String> result = new ArrayList<>();
        for (String key : liveItemKeys) {
            if (Objects.equals(assignedGroup(key), target)) result.add(key);
        }
        return result;
    }

    synchronized List<PreviewTile> collectPreviews(String groupId, Map<String, PreviewTile> itemPreviews, int limit) {
        List<PreviewTile> tiles = new ArrayList<>();
        String gid = normalizeId(groupId);
        if (gid == null || !groups.containsKey(gid) || limit <= 0) return tiles;

        // Direct subgroups first (as mini folder tiles), then direct items, then descendant items.
        for (Group child : childGroups(gid)) {
            if (tiles.size() >= limit) return tiles;
            tiles.add(new PreviewTile("group", child.name(), "目录"));
        }

        Map<String, List<String>> byGroup = new HashMap<>();
        for (Map.Entry<String, PreviewTile> entry : itemPreviews.entrySet()) {
            String assigned = assignedGroup(entry.getKey());
            if (assigned != null) {
                byGroup.computeIfAbsent(assigned, k -> new ArrayList<>()).add(entry.getKey());
            }
        }

        List<String> queue = new ArrayList<>();
        Set<String> visited = new HashSet<>();
        queue.add(gid);
        visited.add(gid);
        for (int i = 0; i < queue.size() && tiles.size() < limit; i++) {
            String cur = queue.get(i);
            List<String> keys = byGroup.get(cur);
            if (keys != null) {
                for (String key : keys) {
                    if (tiles.size() >= limit) return tiles;
                    PreviewTile tile = itemPreviews.get(key);
                    if (tile != null) tiles.add(tile);
                }
            }
            for (Group child : childGroups(cur)) {
                if (visited.add(child.id())) queue.add(child.id());
            }
        }
        return tiles;
    }
}
