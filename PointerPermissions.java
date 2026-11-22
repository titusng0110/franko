final class PointerPermissions {
    private PointerPermissions() {}

    static PtrPermission regionPermission(SastNode expr) {
        if (expr.kind == SastKind.DEREF) {
            return pointerPermission(expr.expr.type);
        }

        if (expr.kind == SastKind.ARRAY_ACCESS) {
            return regionPermission(expr.target);
        }

        if (expr.kind == SastKind.MEMBER_ACCESS) {
            return regionPermission(expr.target);
        }

        return PtrPermission.OWNER;
    }

    static PtrPermission pointerPermission(SastType type) {
        return type.kind == SastTypeKind.PTR
                ? type.permission
                : PtrPermission.OWNER;
    }

    static boolean isPermissionDowngrade(
            SastType sourceType,
            SastType targetType
    ) {
        return sourceType.kind == SastTypeKind.PTR
                && targetType.kind == SastTypeKind.PTR
                && sourceType.referencedType.equals(targetType.referencedType)
                && sourceType.permission.allows(targetType.permission);
    }

    static boolean isStaticArrayViewDecay(
            SastType sourceType,
            SastType targetType
    ) {
        if (sourceType.kind != SastTypeKind.PTR
                || targetType.kind != SastTypeKind.PTR) {
            return false;
        }

        if (targetType.permission == PtrPermission.OWNER) {
            return false;
        }

        if (!sourceType.permission.allows(targetType.permission)) {
            return false;
        }

        if (sourceType.referencedType.kind != SastTypeKind.STATIC_ARRAY
                || targetType.referencedType.kind != SastTypeKind.DYNAMIC_ARRAY) {
            return false;
        }

        return sourceType.referencedType.elementType.equals(
                targetType.referencedType.elementType);
    }

    static boolean isPointerConversion(
            SastType sourceType,
            SastType targetType
    ) {
        return isPermissionDowngrade(sourceType, targetType)
                || isStaticArrayViewDecay(sourceType, targetType);
    }

    static boolean containsWritablePointerStack(SastType type) {
        if (type == null) {
            return false;
        }

        if (type.kind == SastTypeKind.PTR) {
            if (type.permission != PtrPermission.READ_ONLY
                    && type.referencedType != null
                    && type.referencedType.kind == SastTypeKind.PTR) {
                return true;
            }

            return containsWritablePointerStack(type.referencedType);
        }

        if (type.kind == SastTypeKind.DYNAMIC_ARRAY
                || type.kind == SastTypeKind.STATIC_ARRAY) {
            return containsWritablePointerStack(type.elementType);
        }

        if (type.kind == SastTypeKind.TUPLE) {
            for (FieldSymbol field : type.fields) {
                if (field != null && containsWritablePointerStack(field.type)) {
                    return true;
                }
            }
        }

        return false;
    }

    static boolean containsWritablePointerStack(AstNode type) {
        if (type == null) {
            return false;
        }

        if (type.kind == AstKind.PTR_TYPE) {
            if (type.permission != PtrPermission.READ_ONLY
                    && type.type != null
                    && type.type.kind == AstKind.PTR_TYPE) {
                return true;
            }

            return containsWritablePointerStack(type.type);
        }

        if (type.kind == AstKind.DYNAMIC_ARRAY_TYPE
                || type.kind == AstKind.STATIC_ARRAY_TYPE) {
            return containsWritablePointerStack(type.type);
        }

        if (type.kind == AstKind.TUPLE_TYPE) {
            for (AstNode element : type.elements) {
                if (element != null
                        && containsWritablePointerStack(element.type)) {
                    return true;
                }
            }
        }

        if (type.kind == AstKind.STRUCT_TYPE
                && type.genericArgs != null) {
            for (AstNode argument : type.genericArgs) {
                if (argument != null
                        && argument.typeParameter
                        && containsWritablePointerStack(argument.type)) {
                    return true;
                }
            }
        }

        return false;
    }

    static String creationIntrinsic(PtrPermission permission) {
        switch (permission) {
            case OWNER: return "ptr";
            case MUTABLE: return "mview";
            case READ_ONLY: return "view";
            default: throw new IllegalStateException("Unknown permission: " + permission);
        }
    }
}
