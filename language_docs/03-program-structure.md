# 3. Program Structure

A Franko program is a sequence of **top-level items**.

Current valid top-level items are:

- struct declarations;
- generic struct declarations (`#generic struct`);
- global variable declarations;
- function declarations;
- generic function declarations (`#generic func`);
- import directives;
- namespace declarations;
- `#if` declaration conditionals that select among the above (except
  imports).

Struct declarations are described in full in [Structs](27-structs.md). Generic declarations are described in full in [Generics](20-generics.md). Import directives are described in full in [Source Files](02-source-files.md).

## Namespaces

A namespace groups struct, global variable, and function declarations under a qualified name:

```franko
namespace util {
    struct Point {
        int32 x = 1
        int32 y = 2
    }

    int32 offset = 100

    func double_it(int32 v) -> int32 {
        return v + v + offset
    }
}
```

A namespace body may contain struct declarations, global variable declarations, function declarations, nested namespace declarations, and `#if` declaration conditionals. Imports and executable statements are not allowed inside a namespace body.

Variables declared at program scope and variables declared inside a namespace body are both **globals** for all language rules. A namespace only changes the qualified name; it does not change mutability, initialization, or type validity. Every global must declare `const` explicitly, is read-only after initialization, and must have a value-assignable type (see [Declarations](18-declarations.md#184-global-variable-declarations)).

Nested namespaces may be written in two equivalent forms:

```franko
namespace a::b {
    int32 v = 1
}
```

```franko
namespace a {
    namespace b {
        int32 v = 1
    }
}
```

Both forms declare the same namespace, whose full path is `a::b`. A path header (containing `::`) is only valid at the top level: a namespace declared inside a namespace body must use a single name, and its full path is the enclosing path plus that name.

The same namespace may be declared more than once, in the same file or across imported files, in either form; the declarations merge into one namespace. Duplicate symbols inside the merged namespace are rejected exactly like global duplicates.

By convention namespace names are short, lowercase, and underscore-free; a two-word name is written as one word (for example `bignum`). Names starting with `__` mark functions and structs that are internal to their namespace. See [Naming Conventions](37-naming-conventions.md).

### Qualified References

Namespace members are referenced with `::`:

```franko
util::Point p
int32 offset = util::offset
a::b::helper(x)
```

A qualified name always resolves strictly inside the named namespace path, starting from the top level; there is no fallback to the global namespace, no search of enclosing namespaces, and no relative resolution through the current namespace. `a::w` does not find a symbol declared only in `a::b`, and `a::b::x` requires both `a` and `a::b` to be declared namespaces.

### Unqualified References

Inside a namespace, an unqualified name resolves in that namespace first, then falls back to the global namespace. Enclosing namespaces are not searched: code inside `a::b` does not see unqualified names declared in `a` unless they are also visible globally. Outside any namespace, only the global namespace is visible.

### Entry Point

The entry-point function `main` must be declared in the global namespace. A `main` inside a namespace is a compile error. `main` cannot be declared `#generic`.

`main` must be declared in one of two shapes, and it cannot be overloaded:

```franko
func main() -> int32 {
    return 0;
}

func main(view<[[byte]]> args) -> int32 {
    return 0;
}
```

Any other shape (parameters of another type, a different return type) is a compile error.

In the args form, the parameter name is free (`args`, `notargs`, ...). `args[0]` is the program name, and each argument is its raw bytes with no NUL terminator.

Executable statements are **not** currently allowed in global scope.

Invalid global-scope items include:

- assignments;
- function calls;
- `if`;
- `while`;
- `for`;
- `return`;
- blocks;
- array intrinsic calls;
- array initializer assignments.
- expression statements (bare expressions such as `1 + 2`);

Note that some invalid global-scope forms are only invalid in their executable form: a non-constant declaration initializer performs an assignment, an expression-statement call, or indexed element assignments, all of which are executable statements.

Execution should be rooted in a user-defined `main` function.

Example:

```franko
struct Point {
    int32 x
    int32 y = 0
}

const int32 count = 0

func main() -> int32 {
    return 0;
}
```
