import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.concurrent.Executor;

/** Minimal root helper used by v6brain.sh to request Wi-Fi tethering. */
public final class HotspotStarter {

    public static void main(String[] args) throws Exception {
        Object context = createSystemContext();
        Object tethering = context.getClass()
                .getMethod("getSystemService", String.class)
                .invoke(context, "tethering");

        Class<?> builderClass = Class.forName(
                "android.net.TetheringManager$TetheringRequest$Builder");
        Object builder = builderClass.getConstructor(int.class).newInstance(0);
        Object request = builderClass.getMethod("build").invoke(builder);

        Class<?> callbackClass = Class.forName(
                "android.net.TetheringManager$StartTetheringCallback");
        Object callback = Proxy.newProxyInstance(
                callbackClass.getClassLoader(),
                new Class<?>[]{callbackClass},
                new InvocationHandler() {
                    @Override
                    public Object invoke(Object proxy, Method method, Object[] args) {
                        System.out.println("callback " + method.getName());
                        return null;
                    }
                });

        Executor executor = new Executor() {
            @Override
            public void execute(Runnable command) {
                command.run();
            }
        };
        Class<?> requestClass = Class.forName(
                "android.net.TetheringManager$TetheringRequest");
        Method start = tethering.getClass().getMethod(
                "startTethering", requestClass, Executor.class, callbackClass);
        System.out.println("calling startTethering");
        start.invoke(tethering, request, executor, callback);
        System.out.println("request submitted, waiting");
        Thread.sleep(10000L);
        System.out.println("done");
    }

    private static Object createSystemContext() throws Exception {
        Class<?> looper = Class.forName("android.os.Looper");
        looper.getMethod("prepareMainLooper").invoke(null);

        Class<?> activityThreadClass = Class.forName("android.app.ActivityThread");
        Object activityThread = activityThreadClass.getMethod("systemMain").invoke(null);
        Method create = Class.forName("android.app.ContextImpl")
                .getDeclaredMethod("createSystemContext", activityThreadClass);
        create.setAccessible(true);
        Object context = create.invoke(null, activityThread);
        if (context == null) {
            throw new IllegalStateException("createSystemContext returned null");
        }
        return context;
    }

    private HotspotStarter() {}
}
