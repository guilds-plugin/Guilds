import java.lang.reflect.Proxy;
import java.lang.reflect.Method;
import net.milkbowl.vault.economy.Economy;
import net.milkbowl.vault.permission.Permission;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.plugin.ServicePriority;

public final class TestProviders extends JavaPlugin {
    @Override public void onEnable() {
        Economy economy = (Economy) Proxy.newProxyInstance(getClassLoader(), new Class<?>[]{Economy.class}, this::invoke);
        Permission permission = new TestPermission();
        getServer().getServicesManager().register(Economy.class, economy, this, ServicePriority.Normal);
        getServer().getServicesManager().register(Permission.class, permission, this, ServicePriority.Normal);
    }
    private Object invoke(Object proxy, Method method, Object[] args) {
        if (method.getName().equals("getName")) return "CompatibilityTestProvider";
        if (method.getReturnType() == boolean.class) return false;
        if (method.getReturnType() == int.class) return 2;
        if (method.getReturnType() == double.class) return 1000000.0;
        if (method.getReturnType() == String.class) return "Test";
        if (method.getReturnType().isEnum()) return method.getReturnType().getEnumConstants()[0];
        return null;
    }
}
