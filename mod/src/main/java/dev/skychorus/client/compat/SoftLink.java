package dev.skychorus.client.compat;

import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;

/** 按名称访问可选模组，不形成编译或加载依赖。对方改名时在这里得到明确的异常。 */
final class SoftLink {
    private SoftLink() {}

    static Class<?> type(String name) throws ClassNotFoundException {
        return Class.forName(name, false, SoftLink.class.getClassLoader());
    }

    static Method method(Class<?> owner, String name) throws NoSuchMethodException {
        return owner.getMethod(name);
    }

    static Field field(Class<?> owner, String name) throws NoSuchFieldException {
        for (Class<?> c = owner; c != null; c = c.getSuperclass()) {
            for (Field f : c.getDeclaredFields()) {
                if (!f.getName().equals(name)) continue;
                f.setAccessible(true);
                return f;
            }
        }
        throw new NoSuchFieldException(owner.getName() + "." + name);
    }

    /** 对方抛出的运行时异常原样交还，便于区分“已销毁”和“接口变了”。 */
    static Object call(Method method, Object target) throws ReflectiveOperationException {
        try {
            return method.invoke(target);
        } catch (InvocationTargetException e) {
            if (e.getCause() instanceof RuntimeException cause) throw cause;
            throw e;
        }
    }

    static String describe(Throwable e) {
        return e.getClass().getSimpleName() + (e.getMessage() == null ? "" : ": " + e.getMessage());
    }
}
