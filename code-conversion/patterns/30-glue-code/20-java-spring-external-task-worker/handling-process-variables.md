# Handling Process Variables

The basic interaction of execution code and a running process instance is getting and setting process variables.

Check the [README](./README.md) for more details on class-level changes.

## JavaDelegate (Spring) - (Camunda 7)

### Java Object API

```java
    @Override
    public void execute(ExternalTask externalTask, ExternalTaskService externalTaskService) {
        int amount = (int) externalTask.getVariable("amount");
        // do something
        Map<String, Object> variableMap = Map.ofEntries(
            Map.entry("transactionId", "TX12345")
        );
        externalTaskService.complete(externalTask.getId(), variableMap, null);
    }
```

### Typed Value API

```java
    @Override
    public void execute(ExternalTask externalTask, ExternalTaskService externalTaskService) {
        IntegerValue typedAmount = externalTask.getVariableTyped("amount");
        int amount = typedAmount.getValue();
        // do something
        StringValue typedTransactionId = Variables.stringValue("TX12345");
        VariableMap variableMap = Variables.putValueTyped("transactionId", typedTransactionId);
        externalTaskService.complete(externalTask.getId(), variableMap, null);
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

### Complete process-variable map

When the Camunda 7 source reads the complete execution-variable map, keep `ActivatedJob` and pass
`job.getVariablesAsMap()` to the delegate:

```java
    @JobWorker(type = "persistProject", fetchAllVariables = true)
    public Map<String, Object> handleJob(ActivatedJob job) {
        return projectDelegate.persist(job.getVariablesAsMap());
    }
```

An `ActivatedJob` parameter disables implicit variable fetching. Set `fetchAllVariables = true` when
the delegate needs every variable. Never use `@Variable` to request the complete process-variable map.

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

## Completion variable scope

Camunda 7 `complete(id, processVariables, localVariables)` writes each map at its own scope.
The two-argument overload writes only process variables. Passing `null` skips either map.
Inspect each call, its branch conditions, and downstream reads.

Camunda 8 completion accepts one result map. [BPMN mappings](https://docs.camunda.io/docs/components/modeler/bpmn/data-handling/)
control the variables' [scope and propagation](https://docs.camunda.io/docs/components/concepts/variables/).
A worker result alone cannot preserve the separate C7 scopes. See
[local variables](../../10-general/process-variables.md#local-variables) for how Camunda 8 propagates result variables.

Test each branch's process and local visibility and its downstream consumers. If no faithful mapping
exists, then ask the user for a BPMN/worker-scoping decision. Never discard a branch and claim
parity. If deployment blocks testing, then record the blocker and keep parity unresolved.
