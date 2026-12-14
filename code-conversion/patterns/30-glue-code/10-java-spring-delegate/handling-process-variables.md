# Handling Process Variables

The basic interaction of execution code and a running process instance is getting and setting process variables.

Check the [README](./README.md) for more details on class-level changes.

## JavaDelegate (Spring) - (Camunda 7)

### Java Object API

```java
    @Override
    public void execute(DelegateExecution execution) {
        int amount = (int) execution.getVariable("amount");
        // do something...
        execution.setVariable("transactionId", "TX12345");
    }
```

### Typed Value API

```java
    @Override
    public void execute(DelegateExecution execution) {
        IntegerValue typedAmount = execution.getVariableTyped("amount");
        int amount = typedAmount.getValue();
        // do something...
        StringValue typedTransactionId = Variables.stringValue("TX12345");
        execution.setVariable("transactionId", typedTransactionId);
    }
```

## Job Worker (Spring) - (Camunda 8)

### autoComplete = true (default)

```java
    @JobWorker(type = "retrievePaymentAdapter", fetchVariables={"amount"})
    public Map<String, Object> handleJob(JobClient client, ActivatedJob job) {
        int amount = (int) job.getVariablesAsMap().get("amount");
        // do something...
        return Map.of("transactionId", "TX12345");
    }
```

-   _fetchVariables_ can be specified to restrict which variables are fetched from the process instance

### Optional variable reads

`DelegateExecution#getVariable("comment")` returns `null` when the variable is absent.
The migration recipe preserves this for `getVariable(String)` with a nullable map lookup:

```java
Object comment = job.getVariablesAsMap().get("comment");
```

Do not replace it with `job.getVariable("comment")`, which fails for an absent variable.
Check local and typed variable lookups separately; they have different scope or type semantics.

### Date and byte typed values

The recipe converts `DateValue`/`BytesValue` fields and locals to `Date`/`byte[]`
when their initializers are absent, typed reads, or one-/two-argument
`Variables.dateValue`/`byteArrayValue` calls. It preserves grouped declarators
and casts typed reads assigned to converted fields, including `this.field`.
Declarations needed by typed consumers and factory calls outside these
declarations or assignments keep Camunda 7 types with a manual-migration TODO.
Other typed-read contexts stay unchanged for manual migration. A `getValue()`
nested in an unsupported context also keeps its source declaration typed.
A converted factory with a true or computed `isTransient` flag gets a separate
TODO because dropping that metadata can change persistence behavior.

### autoComplete = false (blocking)

```java
    @JobWorker(type = "retrievePaymentAdapter", autoComplete = false)
    public void handleJob(JobClient client, ActivatedJob job, @Variable(name = "amount") int amount) {
        // do something...
        client.newCompleteCommand(job.getKey())
            .variables(Map.of("transactionId", "TX12345"))
            .send()
            .join();
    }
```

-   _@Variable_ can be used to fetch and cast a specific variable. For more information, see [the docs](https://docs.camunda.io/docs/apis-tools/camunda-spring-boot-starter/configuration/#using-variable-recommended).
-   _.send().join()_ is blocking and waits for the response from the cluster

### autoComplete = false (reactive)

```java
    @JobWorker(type = "retrievePaymentAdapter", autoComplete = false)
    public void handleJob(JobClient client, ActivatedJob job, @Variable(name = "amount") int amount) {
        // do something...
        client.newCompleteCommand(job.getKey())
            .variables(Map.of("transactionId", "TX12345"))
            .send()
            .thenApply(jobResponse -> jobResponse)
            .exceptionally(t -> {
                throw new RuntimeException("Could not complete job: " + t.getMessage(), t);
            });
    }
```

-   without _.join()_, the method _.send()_ returns a non-blocking _CamundaFuture_. With _thenApply()_ and _exceptionally()_ the response can be processed
-   this non-blocking programming style is **recommended** by Camunda

## Local variables

### JavaDelegate (Spring) - (Camunda 7)

```java
    @Override
    public void execute(DelegateExecution execution) {
        String customerId = (String) execution.getVariableLocal("customerId");
        // do something...
        execution.setVariableLocal("riskScore", 42);
    }
```

### Job Worker (Spring) - (Camunda 8)

```java
    @JobWorker(type = "assessRisk", fetchVariables = {"customerId"})
    public Map<String, Object> handleJob(ActivatedJob job) {
        String customerId = (String) job.getVariablesAsMap().get("customerId");
        // do something...
        return Map.of("riskScore", 42);
    }
```

-   Camunda 8 doesn't distinguish local and process variables in a job worker. `ActivatedJob` exposes all
    variables visible to the task, and the job result has a single map. The recipe converts `getVariableLocal` to
    `job.getVariable` and `setVariableLocal` to a result-map entry, the same as `setVariable`.
-   C7 `getVariableLocal` reads only the current execution and returns `null` when the local variable is absent. A C8
    job can also receive an inherited variable with the same name. To preserve local-read behavior, define an input
    mapping that exposes the intended local value in the task scope and include it in `fetchVariables`; do not map
    from an ancestor when no local C7 value exists. If the local value is absent but an ancestor defines
    `customerId`, add an input mapping with target `customerId` and no source. This creates a task-local `null` that
    shadows the inherited value; omitting the mapping leaves the ancestor value visible to the worker. See
    [input/output variable mappings](https://docs.camunda.io/docs/components/concepts/variables/#inputoutput-variable-mappings).
-   For an optional local read, use `job.getVariablesAsMap().get("customerId")`, which returns `null` when the key is
    missing. `job.getVariable("customerId")` throws when the variable is absent.
-   The engine merges result variables into the task scope first. If the task doesn't define the variable, for example
    through an input mapping, it propagates to higher scopes. It updates the first scope that defines the variable, or it
    creates the variable in the process instance root scope.
-   To keep `riskScore` local to the task, define it with an input mapping on the task, or use output mappings that don't
    propagate it. Otherwise, it can overwrite a variable with the same name in a higher scope.
-   See [local variables](../../10-general/process-variables.md#local-variables) for the full explanation.
