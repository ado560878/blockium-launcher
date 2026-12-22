package com.blockium.agent;

import java.lang.reflect.Method;

/**
 * Reads a record's components without compiling against records.
 *
 * `PlayerSkin` is a record from 1.16 onwards, but the agent has to load on Java
 * 8 as well, and a class file that mentions `java.lang.reflect.RecordComponent`
 * refuses to load there. Reaching the component list reflectively keeps one agent
 * for every supported Java release.
 */
final class Records {
	private Records() {
	}

	/**
	 * The component accessors of a record type, or an empty array.
	 *
	 * An empty result means the type is not a record, which is the signal to leave
	 * it alone rather than guess at its shape.
	 */
	static Method[] accessors(Class<?> type) {
		try {
			Method getter = Class.class.getMethod("getRecordComponents");
			Object components = getter.invoke(type);
			if (components == null) {
				return new Method[0];
			}

			Object[] array = (Object[]) components;
			Method[] accessors = new Method[array.length];

			for (int index = 0; index < array.length; index++) {
				Object component = array[index];
				Method componentAccessor =
					(Method) component.getClass().getMethod("getAccessor").invoke(component);
				Reflect.accessible(componentAccessor);
				accessors[index] = componentAccessor;
			}

			return accessors;
		} catch (Throwable notARecord) {
			return new Method[0];
		}
	}
}
