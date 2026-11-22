import java.util.Arrays;
import java.util.Locale;

final class DanglingPointerState {
    static final int FLAG_UNKNOWN = 1;
    static final int FLAG_NONNULL = 2;

    final MemoryAnalysisContext context;

    final int pointerCount;
    final int[] pointerVariableIds;
    final int[] pointerIndexByVariable;

    final int variableCount;
    final int varWords;

    long[] frameBits;
    long[] globalBits;
    byte[] originFlags;
    long[] mustDead;
    long[] mayDead;

    private long[] frameSnapshots = new long[0];
    private long[] globalSnapshots = new long[0];
    private byte[] flagSnapshots = new byte[0];
    private long[] mustDeadSnapshots = new long[0];
    private long[] mayDeadSnapshots = new long[0];

    int capacity;
    int snapshotCount;
    final long snapshotRowBytes;
    final int snapshotLimitSlots;

    private int[] activePointerIndices = new int[0];
    private int[] activeVariableWordIds = new int[0];
    private int[] activeVariableWordIndexByWord = new int[0];

    private int activePointerCount;
    private int activeVariableWordCount;
    private int currentFunctionId = -1;

    private int[][] blockLocals = new int[32][];
    private int blockDepth;

    DanglingPointerState(MemoryAnalysisContext context) {
        this.context = context;
        this.pointerCount = context.pointerVariableCount;
        this.pointerVariableIds = context.pointerVariableIds;
        this.pointerIndexByVariable = context.pointerIndexByVariable;
        this.variableCount = context.variables.length;
        this.varWords = Math.max(1, (variableCount + 63) >>> 6);
        this.snapshotRowBytes =
                16L
                        * context.maxActivePointerCount
                        * context.maxActiveVariableWordCount
                + context.maxActivePointerCount
                + 16L * context.maxActiveVariableWordCount;
        this.snapshotLimitSlots = snapshotLimitSlots(snapshotRowBytes);

        frameBits = new long[pointerCount * varWords];
        globalBits = new long[pointerCount * varWords];
        originFlags = new byte[pointerCount];
        mustDead = new long[varWords];
        mayDead = new long[varWords];

        allocateSnapshots(Math.min(
                Math.max(1, context.maxSnapshotDemand),
                snapshotLimitSlots
        ));
    }

    private static int snapshotLimitSlots(long snapshotRowBytes) {
        if (snapshotRowBytes <= 0) {
            return Integer.MAX_VALUE;
        }

        long slots = MemoryAnalysisContext.MAX_SNAPSHOT_ARENA_BYTES
                / snapshotRowBytes;
        return (int) Math.min(Integer.MAX_VALUE, slots);
    }

    long snapshotRowBytes() {
        return snapshotRowBytes;
    }

    private String snapshotComplexity() {
        return count(activePointerCount, "active pointer")
                + " and "
                + count(activeVariableWordCount, "variable word");
    }

    private static String count(int value, String noun) {
        return String.format(Locale.ROOT, "%,d %s%s",
                value, noun, value == 1 ? "" : "s");
    }

    private String snapshotRowOwners() {
        StringBuilder result = new StringBuilder();

        appendOwner(
                result,
                "active pointer",
                context.maxActivePointerCount,
                context.maxActivePointerFunctionId
        );
        appendOwner(
                result,
                "variable word",
                context.maxActiveVariableWordCount,
                context.maxActiveVariableWordFunctionId
        );

        return result.toString();
    }

    private void appendOwner(
            StringBuilder result,
            String noun,
            int value,
            int functionId
    ) {
        if (value <= 0 || functionId < 0 || functionId == currentFunctionId) {
            return;
        }

        if (result.length() > 0) {
            result.append(", ");
        }

        result.append("function '")
                .append(functionName(functionId))
                .append("' with ")
                .append(count(value, noun));
    }

    private String functionName(int functionId) {
        if (functionId < 0
                || functionId >= context.callGraph.functions.length) {
            return "<unknown>";
        }

        Symbol symbol = context.callGraph.functions[functionId];
        return symbol == null ? "<unknown>" : symbol.qualifiedName();
    }

    void setFunction(int functionId) {
        currentFunctionId = functionId;
        activePointerIndices = context.functionPointerIndices[functionId];
        activeVariableWordIds = context.functionVariableWordIds[functionId];
        activePointerCount = activePointerIndices.length;
        activeVariableWordCount = activeVariableWordIds.length;

        if (activeVariableWordIndexByWord.length != varWords) {
            activeVariableWordIndexByWord = new int[varWords];
        }

        Arrays.fill(activeVariableWordIndexByWord, -1);

        for (int i = 0; i < activeVariableWordIds.length; i++) {
            activeVariableWordIndexByWord[activeVariableWordIds[i]] = i;
        }
    }

    void reset() {
        for (int pointer : activePointerIndices) {
            Arrays.fill(
                    frameBits,
                    pointer * varWords,
                    pointer * varWords + varWords,
                    0L
            );
            Arrays.fill(
                    globalBits,
                    pointer * varWords,
                    pointer * varWords + varWords,
                    0L
            );
            originFlags[pointer] = 0;
        }

        for (int word : activeVariableWordIds) {
            mustDead[word] = 0L;
            mayDead[word] = 0L;
        }

        snapshotCount = 0;
        blockDepth = 0;
    }

    int pointerIndex(Symbol symbol) {
        int variableId = context.variableId(symbol);

        if (variableId < 0) {
            return -1;
        }

        return pointerIndexByVariable[variableId];
    }

    int pointerIndexByVariableId(int variableId) {
        if (variableId < 0 || variableId >= pointerIndexByVariable.length) {
            return -1;
        }

        return pointerIndexByVariable[variableId];
    }

    void clearPointer(int pointerIndex) {
        int offset = pointerIndex * varWords;
        Arrays.fill(frameBits, offset, offset + varWords, 0L);
        Arrays.fill(globalBits, offset, offset + varWords, 0L);
        originFlags[pointerIndex] = 0;
    }

    void setPointer(int pointerIndex, DanglingOrigin origin) {
        int offset = pointerIndex * varWords;
        System.arraycopy(origin.frame, 0, frameBits, offset, varWords);
        System.arraycopy(origin.global, 0, globalBits, offset, varWords);
        originFlags[pointerIndex] = origin.flags();
    }

    DanglingOrigin pointerOrigin(int pointerIndex) {
        int offset = pointerIndex * varWords;
        long[] frame = Arrays.copyOfRange(frameBits, offset, offset + varWords);
        long[] global = Arrays.copyOfRange(globalBits, offset, offset + varWords);
        return new DanglingOrigin(
                frame,
                global,
                (originFlags[pointerIndex] & FLAG_UNKNOWN) != 0,
                (originFlags[pointerIndex] & FLAG_NONNULL) != 0
        );
    }

    boolean mustDead(int variableId) {
        return variableId >= 0
                && (mustDead[variableId >>> 6] & (1L << (variableId & 63))) != 0L;
    }

    boolean mayDead(int variableId) {
        return variableId >= 0
                && (mayDead[variableId >>> 6] & (1L << (variableId & 63))) != 0L;
    }

    void markAlive(int variableId) {
        if (variableId < 0) {
            return;
        }

        mustDead[variableId >>> 6] &= ~(1L << (variableId & 63));
        mayDead[variableId >>> 6] &= ~(1L << (variableId & 63));
    }

    void markDead(int variableId) {
        if (variableId < 0) {
            return;
        }

        mustDead[variableId >>> 6] |= 1L << (variableId & 63);
        mayDead[variableId >>> 6] |= 1L << (variableId & 63);
    }

    void enterBlock(SastNode node, int depth) {
        if (depth >= blockLocals.length) {
            blockLocals = Arrays.copyOf(blockLocals, blockLocals.length * 2);
        }

        blockLocals[depth] = context.blockLocalIds(node);
        blockDepth = depth;
    }

    void leaveBlock(SastNode node, int depth, boolean terminated) {
        int[] locals = blockLocals[depth];

        if (!terminated && locals != null) {
            for (int variableId : locals) {
                markDead(variableId);
            }
        }

        blockLocals[depth] = null;
        blockDepth = depth - 1;
    }

    void markLocalsDeadForJump(int targetBlockDepth, int snapshotSlot) {
        int from = Math.max(targetBlockDepth, 0);

        for (int depth = blockDepth; depth >= from; depth--) {
            int[] locals = blockLocals[depth];

            if (locals == null) {
                continue;
            }

            for (int variableId : locals) {
                int word = variableId >>> 6;
                int localWord = activeVariableWordIndexByWord[word];

                if (localWord < 0) {
                    continue;
                }

                int offset = snapshotSlot * activeVariableWordCount + localWord;
                mustDeadSnapshots[offset] |= 1L << (variableId & 63);
                mayDeadSnapshots[offset] |= 1L << (variableId & 63);
            }
        }
    }

    int snapshot() {
        ensureCapacity(snapshotCount + 1);

        int slot = snapshotCount++;

        int pointerBase = slot * activePointerCount;
        int frameBase = slot
                * activePointerCount
                * activeVariableWordCount;
        int variableWordBase = slot * activeVariableWordCount;

        for (int i = 0; i < activePointerCount; i++) {
            int pointer = activePointerIndices[i];
            flagSnapshots[pointerBase + i] = originFlags[pointer];

            for (int j = 0; j < activeVariableWordCount; j++) {
                int word = activeVariableWordIds[j];
                int stateOffset = pointer * varWords + word;
                int snapshotOffset = frameBase
                        + i * activeVariableWordCount
                        + j;
                frameSnapshots[snapshotOffset] = frameBits[stateOffset];
                globalSnapshots[snapshotOffset] = globalBits[stateOffset];
            }
        }

        for (int i = 0; i < activeVariableWordCount; i++) {
            int word = activeVariableWordIds[i];
            mustDeadSnapshots[variableWordBase + i] = mustDead[word];
            mayDeadSnapshots[variableWordBase + i] = mayDead[word];
        }

        return slot;
    }

    void restore(int slot) {
        if (slot < 0) {
            return;
        }

        int pointerBase = slot * activePointerCount;
        int frameBase = slot
                * activePointerCount
                * activeVariableWordCount;
        int variableWordBase = slot * activeVariableWordCount;

        for (int i = 0; i < activePointerCount; i++) {
            int pointer = activePointerIndices[i];
            originFlags[pointer] = flagSnapshots[pointerBase + i];

            for (int j = 0; j < activeVariableWordCount; j++) {
                int word = activeVariableWordIds[j];
                int stateOffset = pointer * varWords + word;
                int snapshotOffset = frameBase
                        + i * activeVariableWordCount
                        + j;
                frameBits[stateOffset] = frameSnapshots[snapshotOffset];
                globalBits[stateOffset] = globalSnapshots[snapshotOffset];
            }
        }

        for (int i = 0; i < activeVariableWordCount; i++) {
            int word = activeVariableWordIds[i];
            mustDead[word] = mustDeadSnapshots[variableWordBase + i];
            mayDead[word] = mayDeadSnapshots[variableWordBase + i];
        }
    }

    private void ensureCapacity(int required) {
        if (required <= capacity) {
            return;
        }

        if (required > snapshotLimitSlots) {
            long projectedBytes = (long) required * snapshotRowBytes;
            throw new MemoryAnalysisContext.SnapshotLimitExceeded(
                    required,
                    projectedBytes,
                    snapshotComplexity(),
                    snapshotRowOwners()
            );
        }

        allocateSnapshots(required);
    }

    private void allocateSnapshots(int newCapacity) {
        frameSnapshots = grow(
                frameSnapshots,
                newCapacity
                        * context.maxActivePointerCount
                        * context.maxActiveVariableWordCount
        );
        globalSnapshots = grow(
                globalSnapshots,
                newCapacity
                        * context.maxActivePointerCount
                        * context.maxActiveVariableWordCount
        );
        flagSnapshots = grow(
                flagSnapshots,
                newCapacity * context.maxActivePointerCount
        );
        mustDeadSnapshots = grow(
                mustDeadSnapshots,
                newCapacity * context.maxActiveVariableWordCount
        );
        mayDeadSnapshots = grow(
                mayDeadSnapshots,
                newCapacity * context.maxActiveVariableWordCount
        );

        capacity = newCapacity;
    }

    private static byte[] grow(byte[] array, int size) {
        return Arrays.copyOf(array, size);
    }

    private static long[] grow(long[] array, int size) {
        return Arrays.copyOf(array, size);
    }

    void mergeAfterIf(
            int before,
            int thenState,
            boolean thenLeaves,
            int elseState,
            boolean elseLeaves,
            boolean hasElse,
            int fallthroughState
    ) {
        int[] continuing = new int[3];
        int count = 0;

        if (!thenLeaves) {
            continuing[count++] = thenState;
        }

        if (hasElse) {
            if (!elseLeaves) {
                continuing[count++] = elseState;
            }
        } else if (fallthroughState >= 0) {
            continuing[count++] = fallthroughState;
        }

        if (count == 0) {
            restore(before);
            return;
        }

        restore(continuing[0]);

        for (int i = 1; i < count; i++) {
            mergeFromSnapshot(continuing[i]);
        }
    }

    void mergeLoopExitStates(int[] slots, int count) {
        if (count <= 0) {
            return;
        }

        restore(slots[0]);

        for (int i = 1; i < count; i++) {
            mergeFromSnapshot(slots[i]);
        }
    }

    void mergeStateIntoCurrent(int slot) {
        mergeFromSnapshot(slot);
    }

    private void mergeFromSnapshot(int slot) {
        int pointerBase = slot * activePointerCount;
        int frameBase = slot
                * activePointerCount
                * activeVariableWordCount;
        int variableWordBase = slot * activeVariableWordCount;

        for (int i = 0; i < activePointerCount; i++) {
            int pointer = activePointerIndices[i];

            for (int j = 0; j < activeVariableWordCount; j++) {
                int word = activeVariableWordIds[j];
                int stateOffset = pointer * varWords + word;
                int snapshotOffset = frameBase
                        + i * activeVariableWordCount
                        + j;
                frameBits[stateOffset] |= frameSnapshots[snapshotOffset];
                globalBits[stateOffset] |= globalSnapshots[snapshotOffset];
            }

            int current = originFlags[pointer] & 0xFF;
            int incoming = flagSnapshots[pointerBase + i] & 0xFF;
            int unknown = (current | incoming) & FLAG_UNKNOWN;
            int nonNull = (current & incoming) & FLAG_NONNULL;
            originFlags[pointer] = (byte) (unknown | nonNull);
        }

        for (int i = 0; i < activeVariableWordCount; i++) {
            int word = activeVariableWordIds[i];
            mustDead[word] &= mustDeadSnapshots[variableWordBase + i];
            mayDead[word] |= mayDeadSnapshots[variableWordBase + i];
        }
    }
}

final class DanglingOrigin {
    final long[] frame;
    final long[] global;
    final boolean unknown;
    final boolean nonNull;

    DanglingOrigin(
            long[] frame,
            long[] global,
            boolean unknown,
            boolean nonNull
    ) {
        this.frame = frame;
        this.global = global;
        this.unknown = unknown;
        this.nonNull = nonNull;
    }

    byte flags() {
        return (byte) ((unknown ? DanglingPointerState.FLAG_UNKNOWN : 0)
                | (nonNull ? DanglingPointerState.FLAG_NONNULL : 0));
    }

    DanglingOrigin withNonNull() {
        if (nonNull) {
            return this;
        }

        return new DanglingOrigin(frame, global, unknown, true);
    }

    DanglingOrigin union(DanglingOrigin other) {
        if (other == null) {
            return this;
        }

        long[] mergedFrame = new long[frame.length];
        long[] mergedGlobal = new long[global.length];

        for (int i = 0; i < frame.length; i++) {
            mergedFrame[i] = frame[i] | other.frame[i];
            mergedGlobal[i] = global[i] | other.global[i];
        }

        return new DanglingOrigin(
                mergedFrame,
                mergedGlobal,
                unknown || other.unknown,
                nonNull && other.nonNull
        );
    }

    boolean hasFrame() {
        for (long word : frame) {
            if (word != 0L) {
                return true;
            }
        }

        return false;
    }

    boolean hasGlobal() {
        for (long word : global) {
            if (word != 0L) {
                return true;
            }
        }

        return false;
    }

    boolean definitelyNull() {
        return !nonNull && !unknown && !hasFrame() && !hasGlobal();
    }

    boolean hasDefiniteDead(long[] mustDeadBits) {
        for (int i = 0; i < frame.length; i++) {
            if ((frame[i] & mustDeadBits[i]) != 0L) {
                return true;
            }
        }

        return false;
    }

    boolean hasPossibleDead(long[] mayDeadBits) {
        for (int i = 0; i < frame.length; i++) {
            if ((frame[i] & mayDeadBits[i]) != 0L) {
                return true;
            }
        }

        return false;
    }
}
