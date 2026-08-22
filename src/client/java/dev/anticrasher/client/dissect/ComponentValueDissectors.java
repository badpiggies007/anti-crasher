package dev.anticrasher.client.dissect;

import java.util.Map;

/**
 * Dispatch table by {@code minecraft:<name>} component type, mirroring {@link PacketDissectors}'
 * packet-type dispatch one level down — a component type only needs an entry here once a real
 * failing packet has actually shown it's a composite value (multiple fields, only part of which
 * is a single NBT tag or string), which is exactly what makes the generic NBT-or-string heuristic
 * in {@link DissectorSupport#tryHeuristicGuess} unsafe to trust as "the whole value" for it.
 */
final class ComponentValueDissectors {
	private static final Map<String, ComponentValueDissector> DISSECTORS = Map.of(
			"minecraft:written_book_content", WrittenBookContentDissector::dissect
	);

	private ComponentValueDissectors() {
	}

	static ComponentValueDissector lookup(String componentTypeName) {
		return componentTypeName != null ? DISSECTORS.get(componentTypeName) : null;
	}
}
