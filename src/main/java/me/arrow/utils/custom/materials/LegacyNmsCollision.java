package me.arrow.utils.custom.materials;

import me.arrow.utils.custom.materials.PEMaterials.CollisionBounds;
import org.bukkit.block.Block;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Isolated reflection adapter for legacy CraftBukkit/NMS collision boxes. */
class LegacyNmsCollision {
    private LegacyNmsCollision() { }

    /* Legacy CraftBukkit/NMS collision access (1.8-1.12). */
    private static volatile Class<?> legacyWorldClass;
    private static volatile Method legacyWorldGetState;
    private static volatile Constructor<?> legacyBlockPositionConstructor;
    private static volatile Method legacyStateGetBlock;
    private static volatile Method legacyUpdateShape;
    private static volatile Method legacyGetCollisionBox;
    private static volatile Field[] legacyBoxFields;
    private static volatile boolean legacyCollisionUnavailable;

    private static volatile Constructor<?> legacyAabbConstructor;
    private static volatile Class<?> legacyAabbClass;

    static List<CollisionBounds> getCollisionBounds(
            Block block,
            boolean voxelShapeApiAvailable,
            boolean boundingBoxApiAvailable) {
        if (block == null
                || voxelShapeApiAvailable
                || boundingBoxApiAvailable
                || legacyCollisionUnavailable) {
            return null;
        }

        try {
            Object worldHandle =
                    block.getWorld()
                            .getClass()
                            .getMethod("getHandle")
                            .invoke(block.getWorld());

            ensureLegacyCollisionAccess(worldHandle);

            if (legacyCollisionUnavailable
                    || legacyWorldGetState == null
                    || legacyBlockPositionConstructor == null
                    || legacyStateGetBlock == null
                    || legacyGetCollisionBox == null) {
                return null;
            }

            Object position =
                    legacyBlockPositionConstructor.newInstance(
                            block.getX(),
                            block.getY(),
                            block.getZ()
                    );

            Object state =
                    legacyWorldGetState.invoke(
                            worldHandle,
                            position
                    );

            if (state == null) {
                return Collections.emptyList();
            }

            Object nmsBlock =
                    legacyStateGetBlock.invoke(state);

            if (nmsBlock == null) {
                return Collections.emptyList();
            }

            /*
             * A large probe box is required by the legacy collision methods on
             * 1.8-1.12:
             *
             *   a(IBlockAccess, BlockPosition, IBlockData, AxisAlignedBB)
             */
            Object probeBox = createLegacyProbeBox();

            Object rawBox;

            synchronized (nmsBlock) {
                if (legacyUpdateShape != null
                        && canSupplyLegacy(
                        legacyUpdateShape.getParameterTypes(),
                        worldHandle,
                        position,
                        state,
                        probeBox
                )) {
                    legacyUpdateShape.invoke(
                            nmsBlock,
                            argumentsForLegacy(
                                    legacyUpdateShape.getParameterTypes(),
                                    worldHandle,
                                    position,
                                    state,
                                    probeBox
                            )
                    );
                }

                rawBox =
                        legacyGetCollisionBox.invoke(
                                nmsBlock,
                                argumentsForLegacy(
                                        legacyGetCollisionBox.getParameterTypes(),
                                        worldHandle,
                                        position,
                                        state,
                                        probeBox
                                )
                        );
            }

            if (rawBox == null) {
                return Collections.emptyList();
            }

            CollisionBounds bounds =
                    readLegacyNmsBox(rawBox);

            return bounds == null
                    ? null
                    : Collections.singletonList(bounds);

        } catch (Throwable ignored) {
            return null;
        }
    }

    private static synchronized void ensureLegacyCollisionAccess(
            Object worldHandle
    ) {
        if (worldHandle == null
                || legacyCollisionUnavailable
                || (legacyWorldClass != null
                && legacyWorldClass == worldHandle.getClass())) {
            return;
        }

        try {
            Method stateMethod = null;

            for (Method method : allMethods(worldHandle.getClass())) {
                if (method.getParameterCount() != 1) {
                    continue;
                }

                String parameter =
                        method.getParameterTypes()[0].getSimpleName();

                String returned =
                        method.getReturnType().getSimpleName();

                if ((parameter.equals("BlockPosition")
                        || parameter.endsWith("BlockPos"))
                        && (returned.contains("IBlockData")
                        || returned.contains("BlockState"))) {

                    stateMethod = accessible(method);
                    break;
                }
            }

            if (stateMethod == null) {
                legacyCollisionUnavailable = true;
                return;
            }

            Class<?> positionClass =
                    stateMethod.getParameterTypes()[0];

            Constructor<?> positionConstructor =
                    positionClass.getDeclaredConstructor(
                            int.class,
                            int.class,
                            int.class
                    );

            positionConstructor.setAccessible(true);

            Object probePosition =
                    positionConstructor.newInstance(
                            0,
                            0,
                            0
                    );

            Object probeState =
                    stateMethod.invoke(
                            worldHandle,
                            probePosition
                    );

            if (probeState == null) {
                legacyCollisionUnavailable = true;
                return;
            }

            Method getBlock = null;

            for (Method method : allMethods(probeState.getClass())) {
                if (method.getParameterCount() == 0
                        && method.getReturnType()
                        .getSimpleName()
                        .equals("Block")) {

                    getBlock = accessible(method);
                    break;
                }
            }

            if (getBlock == null) {
                legacyCollisionUnavailable = true;
                return;
            }

            Object nmsBlock =
                    getBlock.invoke(probeState);

            if (nmsBlock == null) {
                legacyCollisionUnavailable = true;
                return;
            }

            /*
             * Find the old AxisAlignedBB type first.
             */
            Class<?> aabbClass = null;

            outer:
            for (Method method : allMethods(nmsBlock.getClass())) {
                for (Class<?> parameter : method.getParameterTypes()) {
                    if (isLegacyAabbType(parameter)) {
                        aabbClass = parameter;
                        break outer;
                    }
                }
            }

            if (aabbClass != null) {
                try {
                    Constructor<?> constructor =
                            aabbClass.getDeclaredConstructor(
                                    double.class,
                                    double.class,
                                    double.class,
                                    double.class,
                                    double.class,
                                    double.class
                            );

                    constructor.setAccessible(true);

                    legacyAabbClass = aabbClass;
                    legacyAabbConstructor = constructor;

                } catch (Throwable ignored) {
                    legacyAabbClass = null;
                    legacyAabbConstructor = null;
                }
            }

            Object probeAabb = null;

            if (legacyAabbConstructor != null) {
                probeAabb =
                        legacyAabbConstructor.newInstance(
                                -2.0D, -2.0D, -2.0D,
                                18.0D, 18.0D, 18.0D
                        );
            }

            Method updateShape = null;
            Method collisionBox = null;
            int collisionScore = -1;

            for (Method method : allMethods(nmsBlock.getClass())) {
                Class<?>[] parameters =
                        method.getParameterTypes();

                if ((method.getName().equals("updateShape")
                        || method.getName().equals("updateState")
                        || method.getName().equals("a"))
                        && method.getReturnType() == void.class
                        && canSupplyLegacy(
                        parameters,
                        worldHandle,
                        probePosition,
                        probeState,
                        probeAabb
                )) {
                    /*
                     * Prefer update methods with the most context.
                     */
                    if (updateShape == null
                            || parameters.length
                            > updateShape.getParameterCount()) {
                        updateShape = accessible(method);
                    }
                }

                if (isLegacyAabbType(method.getReturnType())
                        && canSupplyLegacy(
                        parameters,
                        worldHandle,
                        probePosition,
                        probeState,
                        probeAabb
                )) {

                    int score = parameters.length;

                    if (score > collisionScore) {
                        collisionBox = accessible(method);
                        collisionScore = score;
                    }
                }
            }

            if (collisionBox == null) {
                legacyCollisionUnavailable = true;
                return;
            }

            legacyWorldClass =
                    worldHandle.getClass();

            legacyWorldGetState =
                    stateMethod;

            legacyBlockPositionConstructor =
                    positionConstructor;

            legacyStateGetBlock =
                    getBlock;

            legacyUpdateShape =
                    updateShape;

            legacyGetCollisionBox =
                    collisionBox;

            legacyBoxFields = null;

        } catch (Throwable ignored) {
            legacyCollisionUnavailable = true;
        }
    }

    private static CollisionBounds readLegacyNmsBox(Object rawBox) throws Exception {
        Field[] fields = legacyBoxFields;

        if (fields == null || fields.length != 6 || !fields[0].getDeclaringClass().isInstance(rawBox)) {
            fields = findCoordinateFields(rawBox.getClass());
            legacyBoxFields = fields;
        }

        if (fields == null || fields.length != 6) {
            return null;
        }

        double minX = fields[0].getDouble(rawBox);
        double minY = fields[1].getDouble(rawBox);
        double minZ = fields[2].getDouble(rawBox);
        double maxX = fields[3].getDouble(rawBox);
        double maxY = fields[4].getDouble(rawBox);
        double maxZ = fields[5].getDouble(rawBox);

        if (maxX < minX || maxY < minY || maxZ < minZ) {
            return null;
        }

        return new CollisionBounds(minX, minY, minZ, maxX, maxY, maxZ);
    }

    private static Field[] findCoordinateFields(Class<?> type) {
        String[][] knownNames = {
                {"minX", "minY", "minZ", "maxX", "maxY", "maxZ"},
                {"a", "b", "c", "d", "e", "f"}
        };

        for (String[] names : knownNames) {
            Field[] result = new Field[6];
            boolean valid = true;

            for (int i = 0; i < names.length; i++) {
                try {
                    Field field = type.getDeclaredField(names[i]);
                    field.setAccessible(true);
                    result[i] = field;
                } catch (Throwable ignored) {
                    valid = false;
                    break;
                }
            }

            if (valid) {
                return result;
            }
        }

        List<Field> doubles = new ArrayList<>(6);

        for (Class<?> current = type; current != null; current = current.getSuperclass()) {
            for (Field field : current.getDeclaredFields()) {
                if (field.getType() == double.class && !Modifier.isStatic(field.getModifiers())) {
                    field.setAccessible(true);
                    doubles.add(field);
                }
            }
        }

        return doubles.size() == 6 ? doubles.toArray(new Field[0]) : null;
    }

    private static boolean canSupplyLegacy(
            Class<?>[] parameters,
            Object... candidates
    ) {
        try {
            argumentsForLegacy(parameters, candidates);
            return true;
        } catch (IllegalArgumentException ignored) {
            return false;
        }
    }

    private static Object[] argumentsForLegacy(
            Class<?>[] parameters,
            Object... candidates
    ) {
        Object[] result =
                new Object[parameters.length];

        for (int i = 0; i < parameters.length; i++) {
            Class<?> parameter =
                    parameters[i];

            Object match = null;

            /*
             * Existing runtime objects.
             */
            for (Object candidate : candidates) {
                if (parameter.isInstance(candidate)) {
                    match = candidate;
                    break;
                }
            }

            /*
             * Legacy AxisAlignedBB parameter.
             */
            if (match == null
                    && isLegacyAabbType(parameter)) {

                match = createLegacyProbeBox(parameter);
            }

            if (match == null) {
                throw new IllegalArgumentException(
                        "Unsupported legacy collision parameter: "
                                + parameter.getName()
                );
            }

            result[i] = match;
        }

        return result;
    }

    private static boolean isLegacyAabbType(Class<?> type) {
        if (type == null) {
            return false;
        }

        String name = type.getSimpleName();

        return name.equals("AxisAlignedBB")
                || name.equals("AABB");
    }

    private static Object createLegacyProbeBox() {
        if (legacyAabbConstructor == null) {
            return null;
        }

        try {
            return legacyAabbConstructor.newInstance(
                    -2.0D,
                    -2.0D,
                    -2.0D,
                    18.0D,
                    18.0D,
                    18.0D
            );
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static Object createLegacyProbeBox(Class<?> expectedType) {
        if (!isLegacyAabbType(expectedType)) {
            return null;
        }

        if (legacyAabbConstructor != null
                && legacyAabbClass != null
                && expectedType.isAssignableFrom(legacyAabbClass)) {
            return createLegacyProbeBox();
        }

        try {
            Constructor<?> constructor =
                    expectedType.getDeclaredConstructor(
                            double.class,
                            double.class,
                            double.class,
                            double.class,
                            double.class,
                            double.class
                    );

            constructor.setAccessible(true);

            return constructor.newInstance(
                    -2.0D,
                    -2.0D,
                    -2.0D,
                    18.0D,
                    18.0D,
                    18.0D
            );
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static List<Method> allMethods(Class<?> type) {
        List<Method> result = new ArrayList<>();

        for (Class<?> current = type; current != null; current = current.getSuperclass()) {
            Collections.addAll(result, current.getDeclaredMethods());
        }

        return result;
    }

    private static Method accessible(Method method) {
        method.setAccessible(true);
        return method;
    }
}
