import net.milkbowl.vault.permission.Permission;
public final class TestPermission extends Permission {
    public String getName() { return "CompatibilityTestProvider"; }
    public boolean isEnabled() { return true; }
    public boolean hasSuperPermsCompat() { return true; }
    public boolean playerHas(String w, String p, String n) { return false; }
    public boolean playerAdd(String w, String p, String n) { return true; }
    public boolean playerRemove(String w, String p, String n) { return true; }
    public boolean groupHas(String w, String g, String n) { return false; }
    public boolean groupAdd(String w, String g, String n) { return true; }
    public boolean groupRemove(String w, String g, String n) { return true; }
    public boolean playerInGroup(String w, String p, String g) { return false; }
    public boolean playerAddGroup(String w, String p, String g) { return true; }
    public boolean playerRemoveGroup(String w, String p, String g) { return true; }
    public String[] getPlayerGroups(String w, String p) { return new String[0]; }
    public String getPrimaryGroup(String w, String p) { return "default"; }
    public String[] getGroups() { return new String[] {"default"}; }
    public boolean hasGroupSupport() { return true; }
}
