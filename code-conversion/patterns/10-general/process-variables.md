# Handling Process Variables

Handling of process variables in Camunda 7 is a complex topic. The engine supports various value types: primitive types like boolean, bytes, integer and string; file; object; and json and xml representations. The client code and glue code can specify how the variables are stored in the engine database. Camunda 7 offers two approaches to handle process variables: the [Java Object API](https://docs.camunda.org/manual/latest/user-guide/process-engine/variables/#java-object-api), and the [Typed Value API](https://docs.camunda.org/manual/latest/user-guide/process-engine/variables/#typed-value-api). Both approaches can be used at the same time.

In Camunda 8, all common value types are stored in JSON representation. This simplifies various aspects about handling process variables in client code and glue code.

The code conversion examples cover both Camunda 7 approaches to handle process variables. Naturally, both approaches are converted into the simplified JSON representation approach in Camunda 8.

## Local variables

Camunda 7 code chooses the variable scope. Methods such as `setVariable` and `setVariableLocal`, or the local-variables
argument of `ExternalTaskService#complete`, decide whether a variable is written to the current execution or to a
higher scope.

Camunda 8 job workers can't choose the scope. A job result has no separate local and process variable maps. The engine
merges the result into the process instance by applying [variable propagation](https://docs.camunda.io/docs/components/concepts/variables/#variable-propagation):

1. The engine merges each result variable into the scope of the task first.
2. If the task scope defines a variable with the same name, for example through an input mapping, the engine updates that
   local variable.
3. If not, the variable propagates to higher scopes, such as an embedded subprocess or the process instance. It updates the
   first scope that defines a variable with this name.
4. If no scope defines the variable, the engine creates it in the root scope of the process instance.

If the task has output mappings, the engine creates the job result variables as local variables of the task. Only the
mapped variables propagate to higher scopes.

The BPMN model controls variable scope in Camunda 8:

* Add an [input mapping](https://docs.camunda.io/docs/components/concepts/variables/#inputoutput-variable-mappings) to
  define a local variable on a task, subprocess, or call activity. A worker result with this name then updates the local
  variable instead of a process variable.
* Add output mappings to keep job result variables local to the task and propagate only selected variables.

Client code that sets variables directly on an element instance can still create local variables. Use
`newSetVariablesCommand(elementInstanceKey).variables(variables).local(true)`.

As a result, migrating `setVariableLocal` to a plain worker result changes behavior unless the BPMN model has a matching
input or output mapping. Without a mapping, the variable can overwrite a variable with the same name in a higher scope,
or become visible to the whole process instance. For each local variable, check its readers and any variable with the same
name in a higher scope. Then add the input or output mapping that keeps the variable in the scope the readers expect.

See the detailed patterns:

* [Process variables in client code](../20-client-code/10-process-engine/handle-process-variables.md)
* [Process variables in glue code (Java Delegate)](../30-glue-code/10-java-spring-delegate/handling-process-variables.md)
* [Process variables in glue code (External Task Worker)](../30-glue-code/20-java-spring-external-task-worker/handling-process-variables.md)
