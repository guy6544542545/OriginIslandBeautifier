package zrx.zeroxware.core

import java.lang.reflect.Field
import java.util.Optional
import java.util.concurrent.ConcurrentHashMap

/*
 * Fields of the firmware's classes, reached by name: vivo's are private and mostly obfuscated.
 * Each is looked up once per class, up through its superclasses, and kept accessible.
 */

private val fieldCache = ConcurrentHashMap<Pair<Class<*>, String>, Optional<Field>>()

/** This class and its superclasses, nearest first. */
fun Class<*>.hierarchy(): Sequence<Class<*>> = generateSequence(this) { it.superclass }

/** Every field of this class and its superclasses, the nearest class's first; not made accessible. */
fun Class<*>.allFields(): Sequence<Field> = hierarchy().flatMap { it.declaredFields.asSequence() }

/** The field [name] declared by this class or its nearest superclass that has one; null if none does. */
fun Class<*>.findField(name: String): Field? = fieldCache.getOrPut(this to name) {
    Optional.ofNullable(
        hierarchy()
            .firstNotNullOfOrNull { type -> runCatching { type.getDeclaredField(name) }.getOrNull() }
            ?.apply { isAccessible = true }
    )
}.orElse(null)

/** [findField] for a field the caller cannot do without: a missing one throws [NoSuchFieldException]. */
fun Class<*>.requireField(name: String): Field = findField(name) ?: throw NoSuchFieldException("$name in ${this.name}")

/** This object's field [name], wherever in its class hierarchy; null if there is none or it cannot be read. */
fun Any.fieldValue(name: String): Any? = runCatching { javaClass.findField(name)?.get(this) }.getOrNull()
