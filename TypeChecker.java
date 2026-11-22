import java.math.BigInteger;
import java.util.HashSet;
import java.util.Objects;
import java.util.Set;

public class TypeChecker {
    private final DiagnosticBag diagnostics;

    public TypeChecker(DiagnosticBag diagnostics) {
        this.diagnostics = Objects.requireNonNull(diagnostics);
    }

    public static boolean sameType(SastType a, SastType b) {
        if (a == null || b == null) {
            return false;
        }

        return a.equals(b);
    }

    public String describeSafe(SastType type) {
        return type == null ? "<null>" : type.describe();
    }

    public boolean isVoidType(SastType t) {
        return t.kind == SastTypeKind.VOID;
    }

    public boolean isIntegral(SastType t) {
        return t.kind == SastTypeKind.PRIMITIVE;
    }

    public boolean isEnumType(SastType t) {
        return t.kind == SastTypeKind.ENUM;
    }

    public SemanticPrimitiveKind enumBackingKind(SastType t) {
        return t.kind == SastTypeKind.ENUM ? t.enumSymbol.backingKind : null;
    }

    public boolean isValuePreservingEnumToIntegerCast(SastType enumType, SemanticPrimitiveKind targetKind) {
        if (enumType == null || targetKind == null) {
            return false;
        }

        SemanticPrimitiveKind backingKind = enumType.enumSymbol.backingKind;

        if (backingKind == targetKind) {
            return true;
        }

        return isValuePreservingIntegerWidening(backingKind, targetKind);
    }

    public static BigInteger wrapBigIntegerToPrimitive(BigInteger value, SemanticPrimitiveKind kind) {
        if (value == null || kind == null) {
            return BigInteger.ZERO;
        }

        int bits = bitWidth(kind);
        BigInteger modulus = BigInteger.valueOf(2).pow(bits);
        BigInteger wrapped = value.mod(modulus);

        if (isSigned(kind)) {
            BigInteger half = BigInteger.valueOf(2).pow(bits - 1);

            if (wrapped.compareTo(half) >= 0) {
                wrapped = wrapped.subtract(modulus);
            }
        }

        return wrapped;
    }

    public boolean isSignedIntegral(SastType t) {
        SemanticPrimitiveKind kind = primitiveKindOf(t);
        return kind != null && isSigned(kind);
    }

    public boolean isUnsignedIntegral(SastType t) {
        SemanticPrimitiveKind kind = primitiveKindOf(t);
        return kind != null && !isSigned(kind);
    }

    public boolean isArrayType(SastType t) {
        return t.kind == SastTypeKind.DYNAMIC_ARRAY
                || t.kind == SastTypeKind.STATIC_ARRAY;
    }

    public boolean isDynamicArrayType(SastType t) {
        return t.kind == SastTypeKind.DYNAMIC_ARRAY;
    }

    public boolean isStaticArrayType(SastType t) {
        return t.kind == SastTypeKind.STATIC_ARRAY;
    }

    public boolean isPointerType(SastType t) {
        return t.kind == SastTypeKind.PTR;
    }

    public boolean containsPointerInAggregateStorage(SastType type) {
        return containsPointerInAggregateStorage(type, new HashSet<>());
    }

    private boolean containsPointerInAggregateStorage(
            SastType type,
            Set<SastType> visiting
    ) {
        if (type == null) {
            return false;
        }

        if (type.kind == SastTypeKind.PTR) {
            return true;
        }

        if (type.kind == SastTypeKind.DYNAMIC_ARRAY
                || type.kind == SastTypeKind.STATIC_ARRAY) {
            return containsPointerInAggregateStorage(type.elementType, visiting);
        }

        if (type.kind == SastTypeKind.STRUCT) {
            if (type.structSymbol == null) {
                return false;
            }

            if (!visiting.add(type)) {
                return false;
            }

            try {
                for (FieldSymbol field : type.structSymbol.fields) {
                    if (containsPointerInAggregateStorage(field.type, visiting)) {
                        return true;
                    }
                }

                return false;
            } finally {
                visiting.remove(type);
            }
        }

        if (type.kind == SastTypeKind.TUPLE) {
            if (!visiting.add(type)) {
                return false;
            }

            try {
                for (FieldSymbol field : type.fields) {
                    if (containsPointerInAggregateStorage(field.type, visiting)) {
                        return true;
                    }
                }

                return false;
            } finally {
                visiting.remove(type);
            }
        }

        return false;
    }

    public void ensureNoPointerInAggregateStorage(
            SastType type,
            String where
    ) {
        if (type != null && containsPointerInAggregateStorage(type)) {
            diagnostics.error(where
                    + " has type '"
                    + describeSafe(type)
                    + "': pointers cannot appear in struct fields, static array elements, dynamic array elements, tuple elements, or nested aggregates, recursively. Pointers are downward-only values that are passed to callees, never stored in aggregates. Remove the pointer from the aggregate, use a dynamic array with a separate length or a pool index from franko/pool for linked data, or keep the pointer as a direct variable, parameter, or read-only global.");
        }
    }

    public boolean isAssignableType(SastType t) {
        return isAssignableType(t, new HashSet<>());
    }

    private boolean isAssignableType(
            SastType t,
            Set<SastType> visited
    ) {
        if (t == null) {
            return false;
        }

        if (t.kind == SastTypeKind.PRIMITIVE
                || t.kind == SastTypeKind.PTR
                || t.kind == SastTypeKind.ENUM) {
            return true;
        }

        if (t.kind == SastTypeKind.STRUCT) {
            if (!visited.add(t)) {
                return false;
            }

            boolean assignable = true;

            for (FieldSymbol field : t.structSymbol.fields) {
                if (field.type.kind == SastTypeKind.PTR) {
                    assignable = false;
                    break;
                }

                if (field.type.kind == SastTypeKind.DYNAMIC_ARRAY
                        || field.type.kind == SastTypeKind.STATIC_ARRAY) {
                    assignable = false;
                    break;
                }

                if (!isAssignableType(field.type, visited)) {
                    assignable = false;
                    break;
                }
            }

            visited.remove(t);

            return assignable;
        }

        if (t.kind == SastTypeKind.TUPLE) {
            if (!visited.add(t)) {
                return false;
            }

            boolean assignable = true;

            for (FieldSymbol field : t.fields) {
                if (field.type.kind == SastTypeKind.PTR) {
                    assignable = false;
                    break;
                }

                if (field.type.kind == SastTypeKind.DYNAMIC_ARRAY
                        || field.type.kind == SastTypeKind.STATIC_ARRAY) {
                    assignable = false;
                    break;
                }

                if (!isAssignableType(field.type, visited)) {
                    assignable = false;
                    break;
                }
            }

            visited.remove(t);

            return assignable;
        }

        return false;
    }

    public boolean isPassableByValueType(SastType t) {
        return isPassableByValueType(t, new HashSet<>());
    }

    private boolean isPassableByValueType(
            SastType t,
            Set<SastType> visited
    ) {
        if (t == null) {
            return false;
        }

        if (t.kind == SastTypeKind.PRIMITIVE
                || t.kind == SastTypeKind.PTR
                || t.kind == SastTypeKind.ENUM) {
            return true;
        }

        if (t.kind == SastTypeKind.STRUCT) {
            if (!visited.add(t)) {
                return false;
            }

            boolean passable = true;

            for (FieldSymbol field : t.structSymbol.fields) {
                if (field.type.kind == SastTypeKind.PTR) {
                    passable = false;
                    break;
                }

                if (field.type.kind == SastTypeKind.DYNAMIC_ARRAY
                        || field.type.kind == SastTypeKind.STATIC_ARRAY) {
                    passable = false;
                    break;
                }

                if (!isPassableByValueType(field.type, visited)) {
                    passable = false;
                    break;
                }
            }

            visited.remove(t);

            return passable;
        }

        if (t.kind == SastTypeKind.TUPLE) {
            if (!visited.add(t)) {
                return false;
            }

            boolean passable = true;

            for (FieldSymbol field : t.fields) {
                if (field.type.kind == SastTypeKind.PTR) {
                    passable = false;
                    break;
                }

                if (field.type.kind == SastTypeKind.DYNAMIC_ARRAY
                        || field.type.kind == SastTypeKind.STATIC_ARRAY) {
                    passable = false;
                    break;
                }

                if (!isPassableByValueType(field.type, visited)) {
                    passable = false;
                    break;
                }
            }

            visited.remove(t);

            return passable;
        }

        return false;
    }

    public boolean isReturnableByValueType(SastType t) {
        return isReturnableByValueType(t, new HashSet<>());
    }

    private boolean isReturnableByValueType(
            SastType t,
            Set<SastType> visited
    ) {
        if (t == null) {
            return false;
        }

        if (t.kind == SastTypeKind.PRIMITIVE
                || t.kind == SastTypeKind.ENUM) {
            return true;
        }

        if (t.kind == SastTypeKind.PTR
                || t.kind == SastTypeKind.DYNAMIC_ARRAY
                || t.kind == SastTypeKind.STATIC_ARRAY) {
            return false;
        }

        if (t.kind == SastTypeKind.STRUCT) {
            if (!visited.add(t)) {
                return false;
            }

            boolean returnable = true;

            for (FieldSymbol field : t.structSymbol.fields) {
                if (field.type.kind == SastTypeKind.PTR) {
                    returnable = false;
                    break;
                }

                if (field.type.kind == SastTypeKind.DYNAMIC_ARRAY
                        || field.type.kind == SastTypeKind.STATIC_ARRAY) {
                    returnable = false;
                    break;
                }

                if (!isReturnableByValueType(field.type, visited)) {
                    returnable = false;
                    break;
                }
            }

            visited.remove(t);

            return returnable;
        }

        if (t.kind == SastTypeKind.TUPLE) {
            if (!visited.add(t)) {
                return false;
            }

            boolean returnable = true;

            for (FieldSymbol field : t.fields) {
                if (field.type.kind == SastTypeKind.PTR) {
                    returnable = false;
                    break;
                }

                if (field.type.kind == SastTypeKind.DYNAMIC_ARRAY
                        || field.type.kind == SastTypeKind.STATIC_ARRAY) {
                    returnable = false;
                    break;
                }

                if (!isReturnableByValueType(field.type, visited)) {
                    returnable = false;
                    break;
                }
            }

            visited.remove(t);

            return returnable;
        }

        return false;
    }

    public boolean ensureNoWritablePointerStack(SastType type, String where) {
        if (!PointerPermissions.containsWritablePointerStack(type)) {
            return true;
        }

        diagnostics.error(where
                + " has type '"
                + describeSafe(type)
                + "': ptr<T> and mview<T> cannot point to another pointer."
                + " A writable pointer-to-pointer would let a callee replace"
                + " a pointer in caller storage, so pointer stacks must be"
                + " read-only. Use view<T> for every outer level, or pass the"
                + " inner pointer directly.");
        return false;
    }

    public boolean isNullType(SastType t) {
        return t.kind == SastTypeKind.NULL;
    }

    public boolean isValidFunctionReturnType(SastType t) {
        return isVoidType(t) || isReturnableByValueType(t);
    }

    public SemanticPrimitiveKind primitiveKindOf(SastType type) {
        return type.kind == SastTypeKind.PRIMITIVE ? type.primitive : null;
    }

    public SastType elementTypeOfArray(SastType type) {
        if (type.kind == SastTypeKind.DYNAMIC_ARRAY) {
            return type.elementType;
        }

        if (type.kind == SastTypeKind.STATIC_ARRAY) {
            return type.elementType;
        }

        return null;
    }

    public SastType referencedTypeOfPointer(SastType type) {
        return type.kind == SastTypeKind.PTR ? type.referencedType : null;
    }

    public boolean ensureValueExpression(
            SastNode expr,
            String where
    ) {
        if (expr == null) {
            diagnostics.error(where + " cannot be null");
            return false;
        }

        if (isVoidType(expr.type)) {
            diagnostics.error(where
                    + " cannot be void. A void expression produces no value, so it cannot"
                    + " be used where a value is required. Use a value-producing"
                    + " expression here, or move the void call to its own statement.");
            return false;
        }

        return true;
    }

    public static boolean isSelfTypeForOwner(
            SastType type,
            StructSymbol owner
    ) {
        if (!(type.kind == SastTypeKind.PTR)) {
            return false;
        }

        if (!(type.referencedType.kind == SastTypeKind.STRUCT)) {
            return false;
        }

        if (type.referencedType.structSymbol == null) {
            return false;
        }

        return type.referencedType.structSymbol.qualifiedName().equals(
                owner.qualifiedName());
    }

    public void ensureNotVoid(SastType t, String message) {
        if (isVoidType(t)) {
            diagnostics.error(message
                    + ", got void. A void expression has no value to satisfy this"
                    + " requirement. Use an expression of the required value type instead.");
        }
    }

    public void ensureIntegral(SastType t, String message) {
        if (!isIntegral(t)) {
            diagnostics.error(message
                    + ", got " + describeSafe(t)
                    + ". Franko accepts only primitive integer types here, with no"
                    + " implicit conversion from enums, pointers, or aggregates. Use a"
                    + " primitive integer expression, or convert the value with an"
                    + " explicit integer cast.");
        }
    }

    public void ensureSignedIntegral(SastType t, String message) {
        if (!isSignedIntegral(t)) {
            diagnostics.error(message
                    + ", got " + describeSafe(t)
                    + ". This operation needs a signed integer so negative values keep"
                    + " their meaning. Use int8, int16, int32, or int64, or cast to a"
                    + " signed type explicitly.");
        }
    }

    public void ensureUnsignedIntegral(SastType t, String message) {
        if (!isUnsignedIntegral(t)) {
            diagnostics.error(message
                    + ", got " + describeSafe(t)
                    + ". This operation needs an unsigned integer so the value cannot be"
                    + " negative. Use an unsigned integer type, and ensure any converted"
                    + " value is nonnegative.");
        }
    }

    public void ensureArrayType(SastType t, String message) {
        if (!isArrayType(t)) {
            diagnostics.error(message
                    + ", got " + describeSafe(t)
                    + ". This operation needs array storage so it can use the element"
                    + " type and length. Use a dynamic array ([T]) or static array"
                    + " ([T, N]); dereference an array pointer with $(...) first.");
        }
    }

    public void ensureDynamicArrayType(SastType t, String message) {
        if (!isDynamicArrayType(t)) {
            diagnostics.error(message
                    + ", got " + describeSafe(t)
                    + ". Only dynamic arrays have a runtime length and owned heap"
                    + " storage that this operation can manage. Declare the receiver as"
                    + " [T], or avoid init/resize/uninit on a static array.");
        }
    }

    public void ensureStaticArrayType(SastType t, String message) {
        if (!isStaticArrayType(t)) {
            diagnostics.error(message
                    + ", got " + describeSafe(t)
                    + ". This operation needs a fixed-size array whose length is known"
                    + " at compile time. Use a static array ([T, N]) instead of a dynamic"
                    + " array.");
        }
    }

    public void ensurePointerType(SastType t, String message) {
        if (!isPointerType(t)) {
            diagnostics.error(message
                    + ", got " + describeSafe(t)
                    + ". This operation requires a pointer to stored data, not a plain"
                    + " value. Pass a ptr<T>, view<T>, or mview<T> value, or take a"
                    + " pointer with view(...) or ptr(...).");
        }
    }

    public void ensureSameType(
            SastType expected,
            SastType actual,
            String message
    ) {
        if (!sameType(expected, actual)) {
            diagnostics.error(message
                    + ": expected "
                    + describeSafe(expected)
                    + ", got "
                    + describeSafe(actual)
                    + ". Franko requires exact type equality here and performs no"
                    + " implicit conversion. Convert the value explicitly, or change the"
                    + " expression to the expected type.");
        }
    }

    public void ensureValidFunctionReturnType(
            SastType type,
            String message
    ) {
        if (type == null) {
            diagnostics.error(message + ": return type is null");
            return;
        }

        if (isValidFunctionReturnType(type)) {
            return;
        }

        if (type.kind == SastTypeKind.PTR) {
            diagnostics.error(message
                    + ": functions cannot return pointer type "
                    + describeSafe(type)
                    + ". Pointers are downward-only values passed to callees and never flow back up through returns. Return a primitive, enum, or value struct/tuple instead, or write the result through an out-parameter that points at non-pointer storage.");
            return;
        }

        if (isArrayType(type)) {
            diagnostics.error(message
                    + ": arrays cannot be returned directly. Returning an array by"
                    + " value would need to transfer or copy its storage, and Franko has"
                    + " no array value-copy semantics. Write the result through an out-parameter that points at non-pointer storage.");
            return;
        }

        diagnostics.error(message
                + ": invalid function return type "
                + describeSafe(type)
                + ". A return type must be void or a returnable-by-value type: a"
                + " primitive, enum, or struct/tuple whose fields are all"
                + " returnable by value with no pointer or array members. Replace the return type with a supported one, or"
                + " write the result through an out-parameter that points at non-pointer storage.");
    }

    public void ensureAssignable(
            SastType targetType,
            SastNode expr,
            String message
    ) {
        if (targetType == null || expr == null || expr.type == null) {
            diagnostics.error(message + ": internal null type");
            return;
        }

        if (isVoidType(targetType)) {
            diagnostics.error(message
                    + ": cannot assign to void type. A void type has no storage, so"
                    + " there is nothing to assign into. Remove the assignment or give"
                    + " the target a concrete value type.");
            return;
        }

        if (isVoidType(expr.type)) {
            diagnostics.error(message
                    + ": cannot assign void value. A void expression produces no value"
                    + " to store. Use a value-producing expression on the right-hand"
                    + " side, or make the void call a separate statement.");
            return;
        }

        if (expr.type.kind == SastTypeKind.NULL) {
            if (!(targetType.kind == SastTypeKind.PTR)) {
                diagnostics.error(message
                        + ": null is only valid for pointer types, got target "
                        + targetType.describe()
                        + ". Null represents the absence of a pointer, not a value for"
                        + " primitives, enums, arrays, structs, or tuples. Assign null"
                        + " to a ptr<T> target, or initialize this target with a"
                        + " concrete value.");
            }
            return;
        }

        if (isArrayType(targetType) || isArrayType(expr.type)) {
            if (isArrayType(targetType)
                    && expr.type.kind == SastTypeKind.PTR
                    && isArrayType(expr.type.referencedType)) {
                if (isStringLiteralView(expr)) {
                    diagnostics.error(message
                            + ": a string literal is a "
                            + expr.type.describe()
                            + " value and cannot be assigned to an array. String"
                            + " literals are read-only views over global bytes, and"
                            + " arrays are populated by explicit copies rather than"
                            + " value assignment. Copy the bytes with"
                            + " '<target>.memcpy(<source>)' instead.");
                } else if (isArrayLiteralView(expr)) {
                    diagnostics.error(message
                            + ": an array literal is a "
                            + expr.type.describe()
                            + " value and cannot be assigned to an array. Array"
                            + " literals are read-only views over global elements, and"
                            + " arrays are populated by explicit copies rather than"
                            + " value assignment. Copy the elements with"
                            + " '<target>.memcpy(<source>)' instead.");
                } else {
                    diagnostics.error(message
                            + ": "
                            + expr.type.describe()
                            + " cannot be assigned to an array. Array assignment would"
                            + " need to copy an unknown length, so Franko only copies"
                            + " arrays through explicit intrinsics. Copy the bytes with"
                            + " '<target>.memcpy(<source>)' instead.");
                }
                return;
            }

            diagnostics.error(message
                    + ": arrays cannot be directly assigned. Arrays are"
                    + " storage-backed values, and ordinary assignment does not copy"
                    + " their elements or manage their lifetime. Copy the elements with"
                    + " '<target>.memcpy(<source>)' or an explicit loop.");
            return;
        }

        if (targetType.kind == SastTypeKind.STRUCT
                && !isAssignableType(targetType)) {
            diagnostics.error(message
                    + ": struct type "
                    + targetType.describe()
                    + " contains non-assignable fields and cannot be assigned"
                    + " as a whole value. A struct is assignable only when every"
                    + " field is a primitive, enum, pointer, or another"
                    + " assignable struct/tuple; arrays require explicit copying."
                    + " Assign the fields individually, or copy array fields with"
                    + " memcpy.");
            return;
        }

        if (targetType.kind == SastTypeKind.TUPLE
                && !isAssignableType(targetType)) {
            diagnostics.error(message
                    + ": tuple type "
                    + targetType.describe()
                    + " contains non-assignable elements and cannot be"
                    + " assigned as a whole value. A tuple is assignable only"
                    + " when every element is a primitive, enum, pointer, or another"
                    + " assignable struct/tuple; arrays require explicit copying."
                    + " Assign the elements individually, or copy array elements with"
                    + " memcpy.");
            return;
        }

        if (targetType.kind == SastTypeKind.ENUM) {
            if (expr.type.kind == SastTypeKind.ENUM) {
                if (expr.type.enumSymbol != targetType.enumSymbol) {
                    diagnostics.error(message
                            + ": expected "
                            + targetType.describe()
                            + ", got "
                            + expr.type.describe()
                            + ". Enum values are nominally typed, so values of"
                            + " different enum types never convert implicitly. Use a"
                            + " variant of the expected enum, or convert through the"
                            + " enum's backing integer with an explicit cast.");
                }
                return;
            }

            diagnostics.error(message
                    + ": expected "
                    + targetType.describe()
                    + ", got "
                    + expr.type.describe()
                    + ". An enum is a distinct nominal type and cannot be"
                    + " interchanged with its backing integer or other values. Assign a"
                    + " variant of the expected enum, or use unsafe_cast<Enum>(integer)"
                    + " when the integer is a valid representation.");
            return;
        }

        if (expr.type.kind == SastTypeKind.ENUM) {
            diagnostics.error(message
                    + ": expected "
                    + targetType.describe()
                    + ", got "
                    + expr.type.describe()
                    + ". An enum value does not implicitly convert to its backing"
                    + " integer or to other types. Assign a value of the target type, or"
                    + " cast the enum to a primitive integer first when assigning to an"
                    + " integer target.");
            return;
        }

        if (targetType.kind == SastTypeKind.PRIMITIVE) {
            if (expr.isConstant()) {
                requireAssignableConstant(
                        expr.constantValue,
                        targetType.primitive,
                        targetType,
                        message
                );
                return;
            }

            if (!sameType(targetType, expr.type)) {
                diagnostics.error(message
                        + ": expected "
                        + targetType.describe()
                        + ", got "
                        + expr.type.describe()
                        + ". Franko does not insert implicit integer conversions, so"
                        + " the expression must already have the expected type. Use a"
                        + " value of that type, or add an explicit cast (or"
                        + " unsafe_cast when narrowing).");
            }

            return;
        }

        if (PointerPermissions.isPermissionDowngrade(expr.type, targetType)
                || PointerPermissions.isStaticArrayViewDecay(expr.type, targetType)) {
            return;
        }

        if (!sameType(targetType, expr.type)) {
            diagnostics.error(message
                    + ": expected "
                    + targetType.describe()
                    + ", got "
                    + expr.type.describe()
                    + ". This context requires the exact target type and performs no"
                    + " implicit conversion. Convert the value explicitly, or change"
                    + " the expression to the expected type.");
        }
    }

    private static boolean isStringLiteralView(SastNode expr) {
        return expr.kind == SastKind.GET_PTR
                && expr.target.kind == SastKind.VAR_EXPR
                && expr.target.symbol.kind == SymbolKind.GLOBAL
                && expr.target.symbol.literalBytes != null;
    }

    private static boolean isArrayLiteralView(SastNode expr) {
        return expr.kind == SastKind.GET_PTR
                && expr.target.kind == SastKind.VAR_EXPR
                && expr.target.symbol.kind == SymbolKind.GLOBAL
                && expr.target.symbol.literalValues != null;
    }

    private void requireAssignableConstant(
            BigInteger value,
            SemanticPrimitiveKind kind,
            SastType targetType,
            String message
    ) {
        if (!fitsBigIntegerToPrimitive(value, kind)) {
            diagnostics.error(message
                    + ": constant value "
                    + value
                    + " does not fit in "
                    + targetType.describe()
                    + ". The target type cannot represent this value, and Franko"
                    + " never truncates or wraps constants silently. Choose a wider"
                    + " target type, or adjust the constant to fit its range.");
        }
    }

    public void ensureSameIntegralTypeOrFit(
            SastNode left,
            SastNode right,
            String op
    ) {
        if (!ensureIntegralOperands(left, right, op)) {
            return;
        }

        boolean leftConst = left.isConstant();
        boolean rightConst = right.isConstant();

        if (leftConst && rightConst) {
            return;
        }

        if (leftConst) {
            requireConstantFitsType(
                    left.constantValue,
                    right.type,
                    "Left constant for operator '" + op + "'"
            );
            return;
        }

        if (rightConst) {
            requireConstantFitsType(
                    right.constantValue,
                    left.type,
                    "Right constant for operator '" + op + "'"
            );
            return;
        }

        if (!sameType(left.type, right.type)) {
            diagnostics.error("Operands of '" + op + "' must have the same integer type, got "
                    + left.type.describe()
                    + " and "
                    + right.type.describe()
                    + ". Franko does not implicitly promote or convert mixed integer"
                    + " widths, because that could hide sign changes or truncation."
                    + " Cast one operand explicitly to the other's type, or make both"
                    + " operands the same type.");
        }
    }

    public void ensureMixedIntegralOperandsWithConstantFit(
            SastNode left,
            SastNode right,
            String op
    ) {
        if (!ensureIntegralOperands(left, right, op)) {
            return;
        }

        boolean leftConst = left.isConstant();
        boolean rightConst = right.isConstant();

        if (leftConst && !rightConst) {
            requireConstantFitsType(
                    left.constantValue,
                    right.type,
                    "Left constant for operator '" + op + "'"
            );
            return;
        }

        if (!leftConst && rightConst) {
            requireConstantFitsType(
                    right.constantValue,
                    left.type,
                    "Right constant for operator '" + op + "'"
            );
        }
    }

    private boolean ensureIntegralOperands(
            SastNode left,
            SastNode right,
            String op
    ) {
        if (left == null || right == null) {
            diagnostics.error("Operands of '" + op + "' cannot be null");
            return false;
        }

        ensureIntegral(left.type, "Left operand of '" + op + "' must be an integer");
        ensureIntegral(right.type, "Right operand of '" + op + "' must be an integer");

        return isIntegral(left.type) && isIntegral(right.type);
    }

    public void ensureValidShiftOperands(
            SastNode left,
            SastNode right,
            String op
    ) {
        if (!ensureIntegralOperands(left, right, op)) {
            return;
        }

        if (left.isConstant()) {
            requireConstantFitsType(
                    left.constantValue,
                    left.type,
                    "Left constant for operator '" + op + "'"
            );
        }

        if (right.isConstant()) {
            if (right.constantValue == null) {
                diagnostics.error("Right constant for operator '" + op + "' has no constant value");
                return;
            }

            if (right.constantValue.signum() < 0) {
                diagnostics.error("Right operand of '" + op + "' cannot be negative. A"
                        + " shift count is a bit offset, so a negative value has no"
                        + " defined meaning. Use a nonnegative constant or an unsigned"
                        + " expression.");
                return;
            }

            SemanticPrimitiveKind leftKind = primitiveKindOf(left.type);

            if (leftKind == null) {
                diagnostics.error("Left operand of '" + op + "' must be a primitive integer, got "
                        + describeSafe(left.type)
                        + ". The left operand determines the bit width and signedness of"
                        + " the shift result. Use a primitive integer value, or cast the"
                        + " operand to one first.");
                return;
            }

            requireConstantFitsPrimitive(
                    right.constantValue,
                    unsignedVariantOf(leftKind),
                    "Right constant for operator '" + op + "'"
            );

            return;
        }

        ensureUnsignedIntegral(
                right.type,
                "Right operand of '" + op + "' must be unsigned"
        );
    }

    public SemanticPrimitiveKind unsignedVariantOf(SemanticPrimitiveKind kind) {
        switch (kind) {
            case INT8, UINT8: return SemanticPrimitiveKind.UINT8;
            case INT16, UINT16: return SemanticPrimitiveKind.UINT16;
            case INT32, UINT32: return SemanticPrimitiveKind.UINT32;
            case INT64, UINT64: return SemanticPrimitiveKind.UINT64;
            default: throw new IllegalStateException("Unknown primitive kind: " + kind);
        }
    }

    public SemanticPrimitiveKind signedVariantOf(SemanticPrimitiveKind kind) {
        switch (kind) {
            case INT8, UINT8: return SemanticPrimitiveKind.INT8;
            case INT16, UINT16: return SemanticPrimitiveKind.INT16;
            case INT32, UINT32: return SemanticPrimitiveKind.INT32;
            case INT64, UINT64: return SemanticPrimitiveKind.INT64;
            default: throw new IllegalStateException("Unknown primitive kind: " + kind);
        }
    }

    public void requireConstantFitsType(
            BigInteger value,
            SastType contextType,
            String message
    ) {
        if (!(contextType.kind == SastTypeKind.PRIMITIVE)) {
            diagnostics.error(message + ": expected primitive integer context, got "
                    + describeSafe(contextType));
            return;
        }

        requireConstantFitsPrimitive(value, contextType.primitive, message);
    }

    public void requireConstantFitsPrimitive(
            BigInteger value,
            SemanticPrimitiveKind kind,
            String message
    ) {
        if (value == null) {
            diagnostics.error(message + ": missing constant value");
            return;
        }

        if (kind == null) {
            diagnostics.error(message + ": missing primitive kind");
            return;
        }

        if (!fitsBigIntegerToPrimitive(value, kind)) {
            diagnostics.error(message
                    + ": constant value "
                    + value
                    + " does not fit in "
                    + kind.name().toLowerCase()
                    + ". The target type cannot represent this value, and Franko"
                    + " never truncates or wraps constants silently. Choose a wider type"
                    + " or adjust the value to fit the target's range.");
        }
    }

    public static boolean fitsBigIntegerToPrimitive(
            BigInteger value,
            SemanticPrimitiveKind kind
    ) {
        if (value == null || kind == null) {
            return false;
        }

        BigInteger two = BigInteger.valueOf(2);
        int bits = bitWidth(kind);

        BigInteger min = isSigned(kind)
                ? two.pow(bits - 1).negate()
                : BigInteger.ZERO;

        BigInteger max = isSigned(kind)
                ? two.pow(bits - 1).subtract(BigInteger.ONE)
                : two.pow(bits).subtract(BigInteger.ONE);

        return value.compareTo(min) >= 0
                && value.compareTo(max) <= 0;
    }

    public static SemanticPrimitiveKind defaultConstantPrimitive(
            BigInteger value
    ) {
        if (value == null) {
            return null;
        }

        for (SemanticPrimitiveKind kind : new SemanticPrimitiveKind[]{
                SemanticPrimitiveKind.INT8,
                SemanticPrimitiveKind.INT16,
                SemanticPrimitiveKind.INT32,
                SemanticPrimitiveKind.INT64
        }) {
            if (fitsBigIntegerToPrimitive(value, kind)) {
                return kind;
            }
        }

        if (value.signum() >= 0
                && fitsBigIntegerToPrimitive(
                        value,
                        SemanticPrimitiveKind.UINT64)) {
            return SemanticPrimitiveKind.UINT64;
        }

        return null;
    }

    public static int primitiveFitCost(
            BigInteger value,
            SemanticPrimitiveKind kind
    ) {
        if (!fitsBigIntegerToPrimitive(value, kind)) {
            return Integer.MAX_VALUE;
        }

        int unsignedPenalty = isSigned(kind) ? 0 : 1;
        return 1 + 2 * bitWidth(kind) + unsignedPenalty;
    }

    public static int bitWidth(SemanticPrimitiveKind kind) {
        switch (kind) {
            case INT8, UINT8: return 8;
            case INT16, UINT16: return 16;
            case INT32, UINT32: return 32;
            case INT64, UINT64: return 64;
            default: throw new IllegalStateException("Unknown primitive kind: " + kind);
        }
    }

    public static boolean isSigned(SemanticPrimitiveKind kind) {
        switch (kind) {
            case INT8, INT16, INT32, INT64: return true;
            case UINT8, UINT16, UINT32, UINT64: return false;
            default: throw new IllegalStateException("Unknown primitive kind: " + kind);
        }
    }

    public static boolean isValuePreservingIntegerWidening(
            SemanticPrimitiveKind from,
            SemanticPrimitiveKind to
    ) {
        if (from == null || to == null || from == to) {
            return false;
        }

        if (bitWidth(to) <= bitWidth(from)) {
            return false;
        }

        if (isSigned(from) == isSigned(to)) {
            return true;
        }

        return !isSigned(from) && isSigned(to);
    }

    public static boolean isUnsigned(SemanticPrimitiveKind kind) {
        return !isSigned(kind);
    }

    public boolean isMemsetSafe(SastType t) {
        return isMemsetSafe(t, new HashSet<>());
    }

    private boolean isMemsetSafe(SastType t, Set<SastType> visited) {
        if (t == null || isVoidType(t)) {
            return false;
        }

        if (t.kind == SastTypeKind.ENUM) {
            return false;
        }

        if (t.kind == SastTypeKind.PRIMITIVE) {
            return true;
        }

        if (t.kind == SastTypeKind.STATIC_ARRAY) {
            return isMemsetSafe(t.elementType, visited);
        }

        if (t.kind == SastTypeKind.STRUCT) {

            if (!visited.add(t)) {
                return false;
            }

            boolean memsetSafe = true;

            for (FieldSymbol field : t.structSymbol.fields) {
                if (!isMemsetSafe(field.type, visited)) {
                    memsetSafe = false;
                    break;
                }
            }

            visited.remove(t);

            return memsetSafe;
        }

        if (t.kind == SastTypeKind.TUPLE) {
            if (!visited.add(t)) {
                return false;
            }

            boolean memsetSafe = true;

            for (FieldSymbol field : t.fields) {
                if (!isMemsetSafe(field.type, visited)) {
                    memsetSafe = false;
                    break;
                }
            }

            visited.remove(t);

            return memsetSafe;
        }

        return false;
    }

    public boolean isFullyDefaultInitialized(SastType t) {
        return isFullyDefaultInitialized(t, new HashSet<>());
    }

    private boolean isFullyDefaultInitialized(
            SastType t,
            Set<SastType> visited
    ) {
        if (t == null) {
            return false;
        }

        if (t.kind == SastTypeKind.ENUM
                || t.kind == SastTypeKind.PTR
                || t.kind == SastTypeKind.DYNAMIC_ARRAY) {
            return true;
        }

        if (t.kind == SastTypeKind.PRIMITIVE) {
            return false;
        }

        if (t.kind == SastTypeKind.STATIC_ARRAY) {
            return isFullyDefaultInitialized(t.elementType, visited);
        }

        if (t.kind == SastTypeKind.STRUCT) {
            if (!visited.add(t)) {
                return false;
            }

            boolean fullyDefaulted = true;

            for (FieldSymbol field : t.structSymbol.fields) {
                if (field.foldedDefault == null
                        && !isFullyDefaultInitialized(field.type, visited)) {
                    fullyDefaulted = false;
                    break;
                }
            }

            visited.remove(t);

            return fullyDefaulted;
        }

        if (t.kind == SastTypeKind.TUPLE) {
            if (!visited.add(t)) {
                return false;
            }

            boolean fullyDefaulted = true;

            for (FieldSymbol field : t.fields) {
                if (!isFullyDefaultInitialized(field.type, visited)) {
                    fullyDefaulted = false;
                    break;
                }
            }

            visited.remove(t);

            return fullyDefaulted;
        }

        return false;
    }

    public boolean hasDefaultValue(SastType t) {
        return hasDefaultValue(t, new HashSet<>());
    }

    private boolean hasDefaultValue(
            SastType t,
            Set<SastType> visited
    ) {
        if (t == null || isVoidType(t)) {
            return false;
        }

        if (t.kind == SastTypeKind.ENUM) {
            return true;
        }

        if (t.kind == SastTypeKind.PRIMITIVE) {
            return false;
        }

        if (t.kind == SastTypeKind.PTR
                || t.kind == SastTypeKind.DYNAMIC_ARRAY) {
            return true;
        }

        if (t.kind == SastTypeKind.STATIC_ARRAY) {
            return hasDefaultValue(t.elementType, visited);
        }

        if (t.kind == SastTypeKind.STRUCT) {
            if (!visited.add(t)) {
                return false;
            }

            boolean hasDefault = false;

            for (FieldSymbol field : t.structSymbol.fields) {
                if (field.foldedDefault != null
                        || hasDefaultValue(field.type, visited)) {
                    hasDefault = true;
                    break;
                }
            }

            visited.remove(t);

            return hasDefault;
        }

        if (t.kind == SastTypeKind.TUPLE) {
            if (!visited.add(t)) {
                return false;
            }

            boolean hasDefault = false;

            for (FieldSymbol field : t.fields) {
                if (hasDefaultValue(field.type, visited)) {
                    hasDefault = true;
                    break;
                }
            }

            visited.remove(t);

            return hasDefault;
        }

        return false;
    }

    public boolean isMemcpySafe(SastType t) {
        return isMemcpySafe(t, new HashSet<>());
    }

    private boolean isMemcpySafe(SastType t, Set<SastType> visited) {
        if (t == null || isVoidType(t)) {
            return false;
        }

        if (t.kind == SastTypeKind.PRIMITIVE
                || t.kind == SastTypeKind.PTR
                || t.kind == SastTypeKind.ENUM) {
            return true;
        }

        if (t.kind == SastTypeKind.STATIC_ARRAY) {
            return isMemcpySafe(t.elementType, visited);
        }

        if (t.kind == SastTypeKind.STRUCT) {

            if (!visited.add(t)) {
                return false;
            }

            boolean memcpySafe = true;

            for (FieldSymbol field : t.structSymbol.fields) {
                if (!isMemcpySafe(field.type, visited)) {
                    memcpySafe = false;
                    break;
                }
            }

            visited.remove(t);

            return memcpySafe;
        }

        if (t.kind == SastTypeKind.TUPLE) {
            if (!visited.add(t)) {
                return false;
            }

            boolean memcpySafe = true;

            for (FieldSymbol field : t.fields) {
                if (!isMemcpySafe(field.type, visited)) {
                    memcpySafe = false;
                    break;
                }
            }

            visited.remove(t);

            return memcpySafe;
        }

        return false;
    }

    public static boolean isByteType(SastType t) {
        return t.kind == SastTypeKind.PRIMITIVE
                && t.primitive == SemanticPrimitiveKind.UINT8;
    }

    public BigInteger parseIntegerLiteral(String val) {
        if (val == null) {
            throw new IllegalArgumentException("null integer literal");
        }

        String s = val.trim();

        if (s.startsWith("+")) {
            s = s.substring(1);
        }

        String lower = s.toLowerCase();

        if (lower.startsWith("0b")) {
            return new BigInteger(s.substring(2), 2);
        }

        if (lower.startsWith("0x")) {
            return new BigInteger(s.substring(2), 16);
        }

        return new BigInteger(s, 10);
    }
}
