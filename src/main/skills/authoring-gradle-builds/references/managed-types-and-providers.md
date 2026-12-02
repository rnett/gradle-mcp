# Managed Types and Providers

Lazy properties, managed objects and containers: the model that keeps configuration cheap and lets the configuration cache store it. The API is in `gradle_docs(path="userguide/properties_providers.md")` and `gradle_docs(path="userguide/lazy_configuration.md")`; what follows is where builds go wrong with it.

- [Reading values](#reading-values)
- [Conventions, `set(null)` and absent providers](#conventions-setnull-and-absent-providers)
- [Finalizing](#finalizing)
- [Property types](#property-types)
- [Managed objects](#managed-objects)
- [Collections and Containers](#collections-and-containers)
- [Eager APIs and their lazy replacements](#eager-apis-and-their-lazy-replacements)
- [Files](#files)
- [Dataflow actions](#dataflow-actions)

## Reading values

Wire properties to each other with `set(provider)`, `map`, `flatMap`, `zip` and `orElse`, and call `get()` only where the value is consumed: a task action, a work action, a value source's `obtain()`. A `get()` during configuration freezes the value at that moment, so a later `set` by the user or another plugin is silently lost, and it drops the task dependency a provider from a task output would have carried (rationale: `gradle_docs(path="userguide/best_practices_tasks.md#avoid_provider_get_outside_task_action", version="current")`).

`providers.provider { ... }` is not a way to defer work to execution. Gradle may evaluate the lambda during configuration, for example when the configuration cache stores the graph, so file, network or process work inside it still runs at configuration time. Put that work in a task action, or in a value source when configuration really needs the result.

## Conventions, `set(null)` and absent providers

A convention is the default a plugin gives; the user's `set` overrides it. Set defaults with `convention(...)`, not `set(...)`, or the user can't tell they overrode one. The three ways of having "no value" behave differently:

| Call | Result when the property is read |
|---|---|
| `set(null)` or `unset()` | The explicit value is discarded; the convention applies again |
| `set(provider)` where the provider has no value | No value, even when a convention is set; the convention does not apply |
| `unsetConvention()` | The convention is removed; with no explicit value there is no value |

So wiring an optional input such as `providers.gradleProperty("x")` straight into a property with a convention turns the convention off whenever the Gradle property is missing. Write `set(providers.gradleProperty("x").orElse(default))`, or give the property no convention and supply the default through `orElse`. `set(null as Provider<T>?)` throws; only the value overload accepts `null`.

## Finalizing

`finalizeValueOnRead()` fixes the value at its first read and suits most plugin-owned properties. `disallowChanges()` closes the property to further `set` calls at a boundary you choose, while still letting the wired provider compute lazily. `finalizeValue()` computes and fixes the value immediately, which realizes upstream providers and tasks; use it only when that is intended.

## Property types

Use `RegularFileProperty` and `DirectoryProperty` for paths, `ConfigurableFileCollection` for file sets, and `ListProperty`, `SetProperty`, `MapProperty` for collections. A path in a `Property<File>` or `Property<String>` loses the task dependency from a producing task and the path normalization the build cache relies on. A `ConfigurableFileCollection` is assembled with `from(...)` and resolved lazily; a `FileCollection` parameter is a read-only view for consumers.

## Managed objects

Declare properties abstract and let Gradle create the object (`objects.newInstance<T>()`, or a nested `abstract val settings: MySettings` with `@get:Nested` on a task), so it gets managed properties, injection and decoration. A class constructed with its constructor has none of those, and its properties aren't tracked (`gradle_docs(path="userguide/gradle_managed_types_intermediate.md")`).

## Collections and Containers

`NamedDomainObjectContainer` holds named, configurable objects (`objects.domainObjectContainer(MyItem::class)`, or an abstract container property on a managed type). Keep it lazy as with tasks: `register` and `named` rather than `create` and `getByName`, `configureEach` rather than `all`, `forEach` or `toList()`, all of which realize every element during configuration.

## Eager APIs and their lazy replacements

| Eager | Lazy |
|---|---|
| `tasks.create(...)`, `container.create(...)` | `register(...)` |
| `getByName(...)`, `getByType<T>()` on a container | `named(...)`, `named<T>(...)` |
| `all { }`, `forEach`, `toList()` | `configureEach { }` |
| `project.file(...)`, `File(...)` | `layout.projectDirectory.file(...)`, `layout.buildDirectory.file(...)` |
| `project(":other").tasks[...]` | a consumable configuration resolved by the consumer ([Configurations and Variants](configurations-and-variants.md#sharing-an-output-with-another-project)) |

## Files

- `File("relative/path")` resolves against the process's working directory, which is the daemon's, not the project's; use `layout.projectDirectory` and `layout.buildDirectory`.
- Keep paths as providers until a task action resolves them. A `File` captured in a task field or extension freezes a path that should have followed `buildDirectory` and other configuration.
- `zipTree` and `tarTree` don't unpack anything until the tree is read, so pass them as inputs instead of expanding archives during configuration. As task inputs they are hashed by content, so a changed entry invalidates the task.
- Iterating or resolving a file collection at configuration time realizes it early (rationale: `gradle_docs(path="userguide/best_practices_tasks.md#avoid_eager_file_collection_apis", version="current")`). `Copy`, `Sync` and `Delete` are in `gradle_docs(path="userguide/working_with_files.md")`.

## Dataflow actions

Dataflow actions (`FlowAction`, registered through `FlowScope`) run work that reacts to the build's outcome, such as an end-of-build notification, and replace `gradle.buildFinished` under the configuration cache. They are incubating and produce no task outputs, so anything that produces files stays a task. Docs: `gradle_docs(path="userguide/dataflow_actions.md")`.
