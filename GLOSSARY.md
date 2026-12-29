# Bloodwing

Bloodwing helps developers read and edit Blood programs in JetBrains IDEs.

## Language

**Blood package**

The unit of source ownership described by a `package.blood` manifest. A package may contain several **namespaces**.

**Workspace member**

A **Blood package** selected by the membership rules of a `workspace.blood` manifest. A package under the workspace directory can remain independent.

**Namespace**

A named group of Blood declarations. Within a **Blood package**, several files can contribute declarations to the same namespace.

**Namespace section**

The part of a source file from one `namespace` declaration to the next, or to the end of the file. Multiple sections can contribute to the same **namespace**.

**Service**

A named set of operations that a Blood function can request in its `needs` clause.

**Layer**

An implementation of a **service**. Multiple layers can implement the same service.
