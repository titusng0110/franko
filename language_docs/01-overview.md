# 1. Overview

Franko is a small statically typed language with:

- fixed-width signed and unsigned integer types;
- structs with named fields (`struct X { int32 n }`);
- tuple types with optional element names (`(int32 val, int32 err)`);
- struct member access using `obj.field` (see [Structs](27-structs.md));
- tuple element access using `t.element` or `t._0` (see [Tuples](29-tuples.md));
- dynamic arrays;
- static arrays;
- typed pointers using `ptr<T>`, `mview<T>`, and `view<T>`, where only
  `view<T>` may point at another pointer;
- explicit pointer operations:
  - `ptr(...)`, `mview(...)`, and `view(...)`;
  - `$(...)`;
- user-defined functions;
- function overloading;
- named and optional function arguments (`f(name = value)` and
  `func f(T x = default)`, see
  [Functions](19-functions.md#1915-named-and-optional-arguments));
- generics with explicit type and value arguments on structs, functions, and
  struct methods (see [Generics](20-generics.md));
- function calls inside function bodies;
- function inlining modifiers `#inline` and `#noinline` (see
  [Functions](19-functions.md));
- struct methods with explicit `self` receivers (`ptr<X> self`, `mview<X> self`, `view<X> self`, see [Methods](28-methods.md));
- `void` and non-`void` return types;
- global variable declarations, which must be declared `const`,
  read-only, and limited to passable-by-value types;
- global function declarations;
- `const` storage on locals and parameters for passable-by-value types
  (globals must declare `const` explicitly; see [Declarations](18-declarations.md));
- assignment;
- blocks;
- `if`;
- `while`;
- `for`;
- `break` and `continue` (with an optional `break N` level, see [Statements](17-statements.md));
- `return`;
- untyped string literals that fold with `+` and compile-time comparisons,
  and materialize as read-only `view<[byte, N]>` values in value positions;
- array intrinsics:
  - `arr.init(size)`;
  - `arr.init_zero(size)`;
  - `arr.resize(size)`;
  - `arr.uninit()`;
  - `arr.memset(value)` and `arr.memset(value, start, count)`;
  - `arr.memcpy(source)` and `arr.memcpy(source, dst_start, src_start, count)`;
  - `arr.memmove(dst_start, src_start, count)`;
  - `arr.memcmp(source)` and `arr.memcmp(source, dst_start, src_start, count)`;
  - `arr.length()`;
  - byte-array searches: `arr.memchr(...)`, `arr.memmem(...)`;
  - byte-array endian accessors: `arr.read_uint16_LE(offset)` … `arr.write_int64_BE(offset, value)`;
  - byte-array bit intrinsics: `read_bit`, `write_bit`, `flip_bit`,
    `swap_bits`, `reverse_bits`, `shift_bits_*`, `popcount`,
    `count_trailing_zeros`, `count_leading_zeros`, and `memset_*` byte fills
    (see [Array Intrinsics](23-array-intrinsics.md));
- array literals as `view<[T, N]>` values over immutable constant
  storage (element type inferred, see [Array Literals](22-array-literals.md));
- struct and tuple aggregate literals, plus local field-wise declaration
  initializers (see [Aggregate Literals](30-aggregate-literals.md));
- struct operator overloading for comparisons and assignments through
  reserved `OPERATOR_*` methods (see [Operators](13-operators.md#1310-struct-operator-overloading));
- enums as nominal types backed by primitive integers, with
  `==`, `!=`, ordering, assignment, `cast`/`unsafe_cast` conversions,
  and `#is_enum` (see [Enums](31-enums.md));
- compile-time reflection:
  - `#if` / `#else` compile-time conditionals in statements and at
    global, namespace, and struct declaration level;
  - target constants `#IS_LINUX`, `#IS_WINDOWS`, `#IS_MACOS`,
    `#IS_X86_64`, and `#IS_ARM64`;
  - type predicates such as `#has_default_value`, `#is_memcpy_safe`,
    `#is_same_type`, `#is_enum`, `#is_assignable`,
    `#is_passable_by_value`, and `#is_returnable_by_value`, accepting
    either a type or a value;
  - canonical type spelling with `#what_type`;
  - compile-time strings with `+` and comparison operators, plus
    `#panic` and `#warning`
    (see [Compile-Time Reflection](35-compile-time-reflection.md));
- imports of other source files (see [Source Files](02-source-files.md));
- namespaces, including nested namespaces, with `::`-qualified references (see [Program Structure](03-program-structure.md));
- FFI modules described by sidecar manifests and C++ bridge blocks (see
  [Foreign Function Interface](34-foreign-function-interface.md));
- standard modules including `franko/algorithm`, `franko/bit`,
  `franko/error`, `franko/stdio`, `franko/os`, `franko/pool`, `franko/limit`,
  `franko/simd`, `franko/string`, and `franko/time`;
- compiler checks for pointer null state, use-after-scope, dynamic
  array lifecycle, pointer capability use, pointer return/store
  restrictions, and private identifier access
  (see [Memory Safety Checking](32-memory-safety-checking.md) and
  [Naming Conventions](37-naming-conventions.md)).

Franko currently does **not** implement:

- nested functions;
- first-class function values;
- anonymous functions or lambdas;
- function pointers;
- general member calls beyond struct methods and the built-in array intrinsics;
- floating-point types;
- a distinct boolean type;
- a built-in string type (strings are byte-array views; the standard
  `franko/string` module provides the `std::String` struct, see
  [String Literals](24-string-literals.md));
- implicit numeric conversions except for fluid integer constants (explicit width changes use `cast<T>(expr)` for widening and `unsafe_cast<T>(expr)` for checked conversions);
- C-style cast syntax;
- a ternary conditional operator;
- `switch` and `do`/`do-while`;
- multiple declarators in one declaration (`int a, b;`);
- tuple destructuring, tuple methods, tuple operators, and tuple casts (see [Tuples](29-tuples.md#2910-restrictions)).

The repository also includes a VS Code extension with syntax highlighting,
bracket matching, comment toggling, and snippets for `.fr` and `.franko`
files (see [`editors/vscode`](../editors/vscode/README.md)).

Build instructions and compiler flags are in the repository
[README](../README.md).
