import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

final class CompileTimeIntrinsics {

    private enum PredicateKind {
        IS_PRIMITIVE,
        IS_ENUM,
        IS_MEMCPY_SAFE,
        HAS_DEFAULT_VALUE,
        IS_MEMSET_SAFE,
        IS_MATCHABLE,
        IS_COMPARABLE,
        IS_ASSIGNABLE,
        IS_PASSABLE_BY_VALUE,
        IS_RETURNABLE_BY_VALUE
    }

    private enum StaticValueKind {
        INT,
        STRING,
        VOID
    }

    private static final SastType BOOL_TYPE =
            SastType.primitive(SemanticPrimitiveKind.UINT8);

    private static final SastType INT32_TYPE =
            SastType.primitive(SemanticPrimitiveKind.INT32);

    private final SymbolTable ctx;
    private final TypeChecker typeChecker;
    private final StaticStringHoister stringHoister;
    private final TargetInfo target;
    private final SemanticTypeResolver typeResolver;
    private final DeferredDirectives directives;

    CompileTimeIntrinsics(
            SymbolTable ctx,
            TargetInfo target,
            StaticStringHoister stringHoister,
            SemanticTypeResolver typeResolver,
            DeferredDirectives directives
    ) {
        this.ctx = ctx;
        this.target = target;
        this.typeChecker = new TypeChecker(ctx.diagnostics());
        this.stringHoister = stringHoister;
        this.typeResolver = typeResolver;
        this.directives = directives == null
                ? new DeferredDirectives()
                : directives;
    }

    SastNode analyzeCall(AstNode call, boolean allowStringMaterialization) {
        StaticValue value = evaluateCall(call.name, call.args, call.span);

        if (value != null && value.kind == StaticValueKind.VOID) {
            ctx.error("#"
                    + call.name
                    + " is only valid as an expression statement or "
                    + "declaration-level item. This intrinsic returns void and "
                    + "is evaluated for its compile-time side effect, so it "
                    + "cannot produce a value in an expression. Call it as a "
                    + "standalone statement or declaration-level directive.");
            return fallback(call.span);
        }

        if (value != null
                && value.kind == StaticValueKind.STRING
                && !allowStringMaterialization) {
            ctx.error("Compile-time string expression has no type and cannot "
                    + "be used here. A string literal materializes only as an "
                    + "assignment value, a function argument, or a return "
                    + "value. Use it in one of those positions, or fold it "
                    + "with another compile-time string using '+' or a "
                    + "comparison. A compile-time string cannot be "
                    + "dereferenced, indexed, accessed as a member, cast, or "
                    + "used in a condition.");
            return fallback(call.span);
        }

        return materialize(value, call.span);
    }

    void analyzeDirective(AstNode call) {
        evaluateCall(call.name, call.args, call.span);
    }

    SastNode analyzeName(AstNode name) {
        return materialize(evaluateName(name.name, name.span), name.span);
    }

    private StaticValue evaluateCall(
            String name,
            List<AstNode> args,
            SourceSpan span
    ) {
        if ("is_primitive".equals(name)) {
            return evaluateTypePredicate(name, args, PredicateKind.IS_PRIMITIVE);
        }

        if ("is_enum".equals(name)) {
            return evaluateTypePredicate(name, args, PredicateKind.IS_ENUM);
        }

        if ("is_memcpy_safe".equals(name)) {
            return evaluateTypePredicate(name, args, PredicateKind.IS_MEMCPY_SAFE);
        }

        if ("has_default_value".equals(name)) {
            return evaluateTypePredicate(name, args, PredicateKind.HAS_DEFAULT_VALUE);
        }

        if ("is_memset_safe".equals(name)) {
            return evaluateTypePredicate(name, args, PredicateKind.IS_MEMSET_SAFE);
        }

        if ("is_same_type".equals(name)) {
            return evaluateSameType(name, args);
        }

        if ("what_type".equals(name)) {
            return evaluateWhatType(name, args);
        }

        if ("panic".equals(name)) {
            return evaluatePanic(name, args, span);
        }

        if ("warning".equals(name)) {
            return evaluateWarning(name, args, span);
        }

        if ("is_matchable".equals(name)) {
            return evaluateTypePredicate(name, args, PredicateKind.IS_MATCHABLE);
        }

        if ("is_comparable".equals(name)) {
            return evaluateTypePredicate(name, args, PredicateKind.IS_COMPARABLE);
        }

        if ("is_assignable".equals(name)) {
            return evaluateTypePredicate(name, args, PredicateKind.IS_ASSIGNABLE);
        }

        if ("is_passable_by_value".equals(name)) {
            return evaluateTypePredicate(name, args, PredicateKind.IS_PASSABLE_BY_VALUE);
        }

        if ("is_returnable_by_value".equals(name)) {
            return evaluateTypePredicate(name, args, PredicateKind.IS_RETURNABLE_BY_VALUE);
        }

        if ("strcat".equals(name)) {
            ctx.error("#strcat has been removed. Use the '+' operator on "
                    + "compile-time string expressions instead, for example "
                    + "\"prefix\" + #what_type(T). String concatenation now "
                    + "folds at compile time.");
            return null;
        }

        if ("strcmp".equals(name)) {
            ctx.error("#strcmp has been removed. Use the comparison operators "
                    + "==, !=, <, >, <=, or >= on compile-time string "
                    + "expressions instead. A compile-time string comparison "
                    + "folds to a uint8 value of 0 or 1.");
            return null;
        }

        ctx.error("Unknown compile-time reflection function '#"
                + name
                + "'. Only the documented built-in # functions such as "
                + "#is_primitive, #what_type, #panic, and #warning are "
                + "recognized during compilation. Check the spelling or "
                + "replace the call with a supported compile-time reflection "
                + "function.");
        return null;
    }

    private StaticValue evaluateName(String name, SourceSpan span) {
        Boolean enabled = null;

        if ("IS_LINUX".equals(name)) {
            enabled = target.isLinux();
        } else if ("IS_WINDOWS".equals(name)) {
            enabled = target.isWindows();
        } else if ("IS_MACOS".equals(name)) {
            enabled = target.isMacos();
        } else if ("IS_X86_64".equals(name)) {
            enabled = target.isX86_64();
        } else if ("IS_ARM64".equals(name)) {
            enabled = target.isArm64();
        }

        if (enabled == null) {
            ctx.diagnostics().push(span);
            try {
                ctx.error("Unknown compile-time reflection name '#"
                        + name
                        + "'. Compile-time names are limited to the five "
                        + "target constants #IS_LINUX, #IS_WINDOWS, #IS_MACOS, "
                        + "#IS_X86_64, and #IS_ARM64. Check the spelling or use "
                        + "one of the supported target constants.");
            } finally {
                ctx.diagnostics().pop();
            }
            return null;
        }

        return StaticValue.integer(
                enabled ? BigInteger.ONE : BigInteger.ZERO,
                BOOL_TYPE
        );
    }

    private boolean testPredicate(PredicateKind kind, SastType type) {
        if (kind == PredicateKind.IS_PRIMITIVE) {
            return type.kind == SastTypeKind.PRIMITIVE;
        }

        if (kind == PredicateKind.IS_ENUM) {
            return type.kind == SastTypeKind.ENUM;
        }

        if (kind == PredicateKind.IS_MEMCPY_SAFE) {
            return typeChecker.isMemcpySafe(type);
        }

        if (kind == PredicateKind.HAS_DEFAULT_VALUE) {
            return typeChecker.hasDefaultValue(type);
        }

        if (kind == PredicateKind.IS_MEMSET_SAFE) {
            return typeChecker.isMemsetSafe(type);
        }

        if (kind == PredicateKind.IS_MATCHABLE) {
            return isMatchable(type);
        }

        if (kind == PredicateKind.IS_COMPARABLE) {
            return isComparable(type);
        }

        if (kind == PredicateKind.IS_ASSIGNABLE) {
            return isAssignable(type);
        }

        if (kind == PredicateKind.IS_PASSABLE_BY_VALUE) {
            return typeChecker.isPassableByValueType(type);
        }

        return typeChecker.isReturnableByValueType(type);
    }

    private StaticValue evaluateTypePredicate(
            String name,
            List<AstNode> args,
            PredicateKind predicate
    ) {
        if (!requireArity(name, args, 1)) {
            return null;
        }

        SastType type = resolveTypeOrValueArgument(args.get(0), name);

        if (type == null) {
            return null;
        }

        BigInteger folded = testPredicate(predicate, type)
                ? BigInteger.ONE
                : BigInteger.ZERO;

        return StaticValue.integer(folded, BOOL_TYPE);
    }

    private StaticValue evaluateSameType(String name, List<AstNode> args) {
        if (!requireArity(name, args, 2)) {
            return null;
        }

        SastType left = resolveTypeOrValueArgument(args.get(0), name);
        SastType right = resolveTypeOrValueArgument(args.get(1), name);

        if (left == null || right == null) {
            return null;
        }

        BigInteger folded = TypeChecker.sameType(left, right)
                ? BigInteger.ONE
                : BigInteger.ZERO;

        return StaticValue.integer(folded, BOOL_TYPE);
    }

    private StaticValue evaluateWhatType(String name, List<AstNode> args) {
        if (!requireArity(name, args, 1)) {
            return null;
        }

        SastType type = resolveTypeOrValueArgument(args.get(0), name);

        if (type == null) {
            return null;
        }

        return StaticValue.string(utf8Bytes(type.mangleKey()));
    }

    private StaticValue evaluatePanic(
            String name,
            List<AstNode> args,
            SourceSpan span
    ) {
        if (!requireArity(name, args, 1)) {
            return null;
        }

        List<BigInteger> message = evaluateStaticStringArgument(
                args.get(0),
                name,
                1
        );

        if (message == null) {
            return null;
        }

        directives.panic(decodeText(message), span);

        return StaticValue.voidValue();
    }

    private StaticValue evaluateWarning(
            String name,
            List<AstNode> args,
            SourceSpan span
    ) {
        if (!requireArity(name, args, 1)) {
            return null;
        }

        List<BigInteger> message = evaluateStaticStringArgument(
                args.get(0),
                name,
                1
        );

        if (message == null) {
            return null;
        }

        directives.warning(decodeText(message), span);

        return StaticValue.voidValue();
    }

    List<BigInteger> evaluateStringExpression(AstNode arg) {
        if (arg == null) {
            return null;
        }

        if (arg.kind == AstKind.STRING_LITERAL) {
            return decodeStringBytes(arg);
        }

        if (arg.kind == AstKind.BINARY && "+".equals(arg.text)) {
            List<BigInteger> left = evaluateStringExpression(arg.left);
            List<BigInteger> right = evaluateStringExpression(arg.right);

            if (left == null || right == null) {
                return null;
            }

            return StringConstantOps.concat(left, right);
        }

        if (arg.kind == AstKind.COMPILE_TIME_CALL) {
            AstNode call = arg;
            StaticValue value = evaluateCall(call.name, call.args, call.span);

            if (value == null || value.kind != StaticValueKind.STRING) {
                return null;
            }

            return value.bytes;
        }

        return null;
    }

    SastNode materializeStringConstant(
            List<BigInteger> bytes,
            SourceSpan span
    ) {
        if (bytes.isEmpty()) {
            return SastNode.nullLiteral(span, SastType.nullType());
        }

        return materializeStaticString(bytes, span);
    }

    private List<BigInteger> evaluateStaticStringArgument(
            AstNode arg,
            String consumerName,
            int position
    ) {
        List<BigInteger> bytes = evaluateStringExpression(arg);

        if (bytes == null) {
            ctx.error("#"
                    + consumerName
                    + " argument "
                    + position
                    + " must be a compile-time string, got "
                    + describeArgumentKind(arg)
                    + ". This intrinsic consumes its string arguments at "
                    + "compile time, so a runtime value or a non-string "
                    + "compile-time result cannot be used. Pass a string "
                    + "literal, #what_type(...), or a '+' concatenation of "
                    + "compile-time strings.");
            return null;
        }

        if (bytes.isEmpty()) {
            ctx.error("Empty compile-time strings are not supported here: a "
                    + "compile-time string argument must have at least one "
                    + "byte (N >= 1). An empty literal is the null view and "
                    + "carries no bytes for this compile-time operation to "
                    + "consume. Write at least one character in the literal or "
                    + "pass a non-empty string expression.");
            return null;
        }

        return bytes;
    }

    private SastNode materialize(
            StaticValue value,
            SourceSpan span
    ) {
        if (value == null) {
            return fallback(span);
        }

        if (value.kind == StaticValueKind.INT) {
            return SastNode.intLiteral(
                    span,
                    value.type,
                    value.value,
                    value.value.toString(10)
            );
        }

        if (value.kind == StaticValueKind.STRING) {
            return materializeStaticString(value.bytes, span);
        }

        return fallback(span);
    }

    private SastNode fallback(SourceSpan span) {
        return SastNode.intLiteral(
                span,
                INT32_TYPE,
                BigInteger.ZERO,
                "0"
        );
    }

    private SastNode materializeStaticString(
            List<BigInteger> bytes,
            SourceSpan span
    ) {
        Symbol global = stringHoister.hoistStaticString(
                bytes,
                span
        );

        SastType arrayType = SastType.staticArray(
                SastType.primitive(SemanticPrimitiveKind.UINT8),
                Integer.toString(bytes.size())
        );

        SastNode target = SastNode.varExpr(
                span,
                arrayType,
                global
        );

        return SastNode.getPtr(
                span,
                SastType.view(arrayType),
                target
        );
    }

    private boolean requireArity(
            String name,
            List<AstNode> args,
            int expected
    ) {
        if (args.size() == expected) {
            return true;
        }

        ctx.error("#"
                + name
                + " expects exactly "
                + expected
                + " argument"
                + (expected == 1 ? "" : "s")
                + ", got "
                + args.size()
                + ". This compile-time intrinsic has a fixed parameter list "
                + "that is checked before evaluation. Pass exactly "
                + expected
                + " argument"
                + (expected == 1 ? "" : "s")
                + " to '#"
                + name
                + "'.");

        return false;
    }

    private SastType resolveTypeOrValueArgument(AstNode arg, String name) {
        SastType type = resolveTypeOrValueArgumentRaw(arg, name);

        if (type == null) {
            return null;
        }

        if (!typeChecker.ensureNoWritablePointerStack(
                type,
                "Argument of '#" + name + "'"
        )) {
            return null;
        }

        return type;
    }

    private SastType resolveTypeOrValueArgumentRaw(AstNode arg, String name) {
        if (arg.kind == AstKind.VAR) {
            Symbol symbol = ctx.resolve(arg.name);

            if (symbol == null) {
                ctx.error("#"
                        + name
                        + " argument '"
                        + arg.name
                        + "' is not a declared variable or type. Compile-time "
                        + "reflection resolves this argument before runtime, so "
                        + "it must name an in-scope variable, global, struct, "
                        + "enum, or type. Declare the name first or pass an "
                        + "existing type or variable.");
                return null;
            }

            return symbol.type;
        }

        if (arg.kind == AstKind.QUALIFIED_NAME) {
            return resolveQualifiedValue(arg, name);
        }

        if (arg.kind == AstKind.STRUCT_TYPE) {
            return resolveStructOrValue(arg, name);
        }

        if (arg.kind == AstKind.COMPILE_TIME_CALL) {
            AstNode call = arg;
            StaticValue value = evaluateCall(call.name, call.args, call.span);

            if (value == null) {
                return null;
            }

            if (value.kind == StaticValueKind.VOID) {
                return SastType.voidType();
            }

            if (value.kind == StaticValueKind.INT) {
                return value.type;
            }

            ctx.error("#"
                    + name
                    + " argument must be a variable identifier or a type, got "
                    + describeStaticValue(value)
                    + ". Compile-time reflection needs a symbol whose type it "
                    + "can inspect, and this expression has no resolvable "
                    + "declaration. Pass a variable name or a type instead of "
                    + "an expression.");
            return null;
        }

        if (arg.isType()) {
            return typeResolver.analyzeNormalType(arg);
        }

        ctx.error("#"
                + name
                + " argument must be a variable identifier or a type, got "
                + describeArgumentKind(arg)
                + ". Compile-time reflection needs a symbol whose type it can "
                + "inspect, and this expression has no resolvable declaration. "
                + "Pass a variable name or a type instead of an expression.");

        return null;
    }

    private SastType resolveStructOrValue(
            AstNode struct,
            String name
    ) {
        if (struct.names == null
                || struct.names.isEmpty()) {
            Symbol variable = ctx.resolve(struct.name);

            if (variable != null) {
                return variable.type;
            }

            StructSymbol symbol = ctx.resolveStruct(struct.name);

            if (symbol != null) {
                return SastType.structType(symbol);
            }

            EnumSymbol enumSymbol = ctx.resolveEnum(struct.name);

            if (enumSymbol != null) {
                return SastType.enumType(enumSymbol);
            }

            ctx.error("#"
                    + name
                    + " argument '"
                    + struct.name
                    + "' is not a declared variable or type. Compile-time "
                    + "reflection resolves this argument before runtime, so it "
                    + "must name an in-scope variable, global, struct, enum, "
                    + "or type. Declare the name first or pass an existing type "
                    + "or variable.");
            return null;
        }

        List<String> fullPath = new ArrayList<>(struct.names);
        fullPath.add(struct.name);
        SastType variantType = tryResolveEnumVariantType(fullPath);

        if (variantType != null) {
            return variantType;
        }

        NamespaceSymbol namespace =
                ctx.resolveNamespace(struct.names);

        if (namespace == null) {
            ctx.error("Unknown namespace '"
                    + String.join("::", struct.names)
                    + "'. The namespace path must name a namespace visible at "
                    + "this point, because reflection resolves qualified names "
                    + "before runtime. Check the spelling or import the module "
                    + "that declares the namespace.");
            return null;
        }

        Symbol variable = ctx.resolveGlobalVarIn(namespace, struct.name);

        if (variable != null) {
            return variable.type;
        }

        StructSymbol symbol = ctx.resolveStructIn(namespace, struct.name);

        if (symbol != null) {
            return SastType.structType(symbol);
        }

        EnumSymbol enumSymbol = ctx.resolveEnumIn(namespace, struct.name);

        if (enumSymbol != null) {
            return SastType.enumType(enumSymbol);
        }

        ctx.error("#"
                + name
                + " argument '"
                + String.join("::", struct.names)
                + "::"
                + struct.name
                + "' is not a declared variable or type. Compile-time "
                + "reflection resolves this argument before runtime, so it "
                + "must name an in-scope variable, global, struct, enum, or "
                + "type. Declare the name first or pass an existing type or "
                + "variable.");
        return null;
    }

    private SastType resolveQualifiedValue(
            AstNode qualified,
            String name
    ) {
        SastType variantType = tryResolveEnumVariantType(qualified.names);

        if (variantType != null) {
            return variantType;
        }

        List<String> namespaceSegments = qualified.names.subList(
                0,
                qualified.names.size() - 1
        );
        String variableName =
                qualified.names.get(qualified.names.size() - 1);

        NamespaceSymbol namespace = ctx.resolveNamespace(namespaceSegments);

        if (namespace == null) {
            ctx.error("Unknown namespace '"
                    + String.join("::", namespaceSegments)
                    + "'. The namespace path must name a namespace visible at "
                    + "this point, because reflection resolves qualified names "
                    + "before runtime. Check the spelling or import the module "
                    + "that declares the namespace.");
            return null;
        }

        Symbol variable = ctx.resolveGlobalVarIn(namespace, variableName);

        if (variable != null) {
            return variable.type;
        }

        StructSymbol symbol = ctx.resolveStructIn(namespace, variableName);

        if (symbol != null) {
            return SastType.structType(symbol);
        }

        EnumSymbol enumSymbol = ctx.resolveEnumReference(
                new ArrayList<>(qualified.names.subList(0, qualified.names.size() - 1)));

        if (enumSymbol != null) {
            EnumVariant variant = enumSymbol.resolveVariant(variableName);

            if (variant != null) {
                return SastType.enumType(enumSymbol);
            }
        }

        ctx.error("#"
                + name
                + " argument '"
                + String.join("::", qualified.names)
                + "' is not a declared variable or type. Compile-time "
                + "reflection resolves this argument before runtime, so it "
                + "must name an in-scope variable, global, struct, enum, or "
                + "type. Declare the name first or pass an existing type or "
                + "variable.");
        return null;
    }

    private SastType tryResolveEnumVariantType(List<String> segments) {
        if (segments.size() < 2) {
            return null;
        }

        List<String> enumPath = segments.subList(0, segments.size() - 1);
        String variantName = segments.get(segments.size() - 1);
        EnumSymbol enumSymbol = ctx.resolveEnumReference(new ArrayList<>(enumPath));

        if (enumSymbol == null) {
            return null;
        }

        if (enumSymbol.resolveVariant(variantName) == null) {
            return null;
        }

        return SastType.enumType(enumSymbol);
    }

    private List<BigInteger> decodeStringBytes(AstNode literal) {
        try {
            return StringLiteralDecoder.toUtf8Bytes(literal);
        } catch (RuntimeException e) {
            ctx.error(e.getMessage());
            return null;
        }
    }

    private static String describeStaticValue(StaticValue value) {
        if (value.kind == StaticValueKind.INT) {
            return "a compile-time integer result";
        }

        if (value.kind == StaticValueKind.STRING) {
            return "a compile-time string result";
        }

        if (value.kind == StaticValueKind.VOID) {
            return "a compile-time void result";
        }

        return "a compile-time value";
    }

    private boolean isMatchable(SastType type) {
        if (type.kind == SastTypeKind.PRIMITIVE
                || type.kind == SastTypeKind.PTR
                || type.kind == SastTypeKind.ENUM) {
            return true;
        }

        if (type.kind == SastTypeKind.STRUCT) {
            return hasComparisonMethod(type.structSymbol, "OPERATOR_EQ");
        }

        return false;
    }

    private boolean isComparable(SastType type) {
        if (type.kind == SastTypeKind.PRIMITIVE
                || type.kind == SastTypeKind.ENUM) {
            return true;
        }

        if (type.kind == SastTypeKind.STRUCT) {
            return hasComparisonMethod(type.structSymbol, "OPERATOR_LT");
        }

        return false;
    }

    private boolean isAssignable(SastType type) {
        if (type.kind == SastTypeKind.PRIMITIVE
                || type.kind == SastTypeKind.PTR
                || type.kind == SastTypeKind.ENUM) {
            return true;
        }

        if (type.kind == SastTypeKind.TUPLE) {
            return typeChecker.isAssignableType(type);
        }

        if (type.kind == SastTypeKind.STRUCT) {
            if (typeChecker.containsPointerInAggregateStorage(type)) {
                return false;
            }

            return typeChecker.isAssignableType(type)
                    || hasSameTypeMoveMethod(type.structSymbol);
        }

        return false;
    }

    private static boolean hasComparisonMethod(
            StructSymbol owner,
            String methodName
    ) {
        SastType structType = SastType.structType(owner);

        for (Symbol method : owner.getMethods(methodName)) {
            if (method.parameters.size() != 2) {
                continue;
            }

            if (!isReadOnlyViewOf(method.parameters.get(0).type, structType)
                    || !isReadOnlyViewOf(
                            method.parameters.get(1).type,
                            structType)) {
                continue;
            }

            if (isUint8(method.returnType())) {
                return true;
            }
        }

        return false;
    }

    private static boolean hasSameTypeMoveMethod(StructSymbol owner) {
        SastType structType = SastType.structType(owner);

        for (Symbol method : owner.getMethods("OPERATOR_MOV")) {
            if (method.parameters.size() != 2) {
                continue;
            }

            if (!isOwnerPointerTo(method.parameters.get(0).type, structType)
                    || !isReadOnlyViewOf(
                            method.parameters.get(1).type,
                            structType)) {
                continue;
            }

            if (method.returnType().kind == SastTypeKind.VOID) {
                return true;
            }
        }

        return false;
    }

    private static boolean isReadOnlyViewOf(
            SastType type,
            SastType referencedType
    ) {
        return type.kind == SastTypeKind.PTR
                && type.permission == PtrPermission.READ_ONLY
                && type.referencedType.equals(referencedType);
    }

    private static boolean isOwnerPointerTo(
            SastType type,
            SastType referencedType
    ) {
        return type.kind == SastTypeKind.PTR
                && type.permission == PtrPermission.OWNER
                && type.referencedType.equals(referencedType);
    }

    private static boolean isUint8(SastType type) {
        return type.kind == SastTypeKind.PRIMITIVE
                && type.primitive == SemanticPrimitiveKind.UINT8;
    }

    private static List<BigInteger> utf8Bytes(String text) {
        List<BigInteger> bytes = new ArrayList<>();

        for (byte b : text.getBytes(StandardCharsets.UTF_8)) {
            bytes.add(BigInteger.valueOf(b & 0xFF));
        }

        return bytes;
    }

    private static String decodeText(List<BigInteger> bytes) {
        byte[] raw = new byte[bytes.size()];

        for (int i = 0; i < bytes.size(); i++) {
            raw[i] = bytes.get(i).byteValue();
        }

        return new String(raw, StandardCharsets.UTF_8);
    }

    private static String describeArgumentKind(AstNode arg) {
        if (arg.kind == AstKind.STRING_LITERAL) {
            return "a string literal";
        }

        if (arg.kind == AstKind.INT) {
            return "an integer literal";
        }

        if (arg.kind == AstKind.ARRAY_LITERAL) {
            return "an array literal";
        }

        if (arg.kind == AstKind.MEMBER_ACCESS) {
            return "a field access";
        }

        if (arg.kind == AstKind.ARRAY_ACCESS) {
            return "an array element";
        }

        if (arg.kind == AstKind.CALL) {
            return "a function call";
        }

        if (arg.kind == AstKind.COMPILE_TIME_CALL) {
            return "a compile-time call";
        }

        if (arg.kind == AstKind.UNARY || arg.kind == AstKind.BINARY) {
            return "an arithmetic expression";
        }

        if (arg.kind == AstKind.NULL) {
            return "null";
        }

        return "an expression";
    }

    private static final class StaticValue {
        final StaticValueKind kind;
        final BigInteger value;
        final SastType type;
        final List<BigInteger> bytes;

        private StaticValue(
                StaticValueKind kind,
                BigInteger value,
                SastType type,
                List<BigInteger> bytes
        ) {
            this.kind = kind;
            this.value = value;
            this.type = type;
            this.bytes = bytes;
        }

        static StaticValue integer(BigInteger value, SastType type) {
            return new StaticValue(StaticValueKind.INT, value, type, List.of());
        }

        static StaticValue string(List<BigInteger> bytes) {
            return new StaticValue(StaticValueKind.STRING, null, null, bytes);
        }

        static StaticValue voidValue() {
            return new StaticValue(StaticValueKind.VOID, null, null, List.of());
        }
    }
}
