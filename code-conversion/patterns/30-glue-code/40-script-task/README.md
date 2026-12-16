# Script Task to Script Connector

In Camunda 7, script tasks run Groovy, JavaScript, or other JSR-223 scripts inside the engine. Camunda 8 only evaluates FEEL in the engine, so scripts in any other language need an external worker. The community [Script Connector](https://github.com/camunda-community-hub/script-connector) is that worker.

**Triage your scripts before migrating them:**

1. **Simple calculations or variable mappings** (e.g. `a + b`, building a map from existing variables): rewrite them in FEEL. A FEEL script task runs inside the engine and needs no worker at all.
2. **Scripts in a supported language** (`groovy`, `javascript`, `kotlin`, `mustache`): keep them and run them with the Script Connector, as described below.
3. **Scripts that call application code** (Spring beans, services, `execution.getProcessEngineServices()`): turn them into a regular [job worker](https://github.com/camunda/camunda-7-to-8-migration-tooling/tree/main/code-conversion/patterns/30-glue-code/10-java-spring-delegate). The Script Connector never gets the Camunda 7 `execution` object or your application context.
4. **JUEL or other unsupported languages**: rewrite them in FEEL or as a job worker. The Script Connector only supports the languages listed above, plus any JSR-223 engine you register yourself.

## What the Diagram Converter produces

The [Diagram Converter](https://docs.camunda.io/docs/guides/migrating-from-camunda-7/migration-tooling/diagram-converter/) prepares script tasks for the Script Connector:

| Camunda 7 script task                          | Camunda 8 result                                                                                                                           |
| ---------------------------------------------- | ------------------------------------------------------------------------------------------------------------------------------------------ |
| `scriptFormat="feel"` (target 8.2+)            | `zeebe:script` with the FEEL expression, evaluated by the engine. No worker needed.                                                         |
| Other `scriptFormat`, inline `<bpmn:script>`   | Job type `script` with headers `language`, `script`, and, if set, `resultVariable`. This matches the Script Connector's legacy contract.     |
| Other `scriptFormat`, `camunda:resource="..."` | Job type `script` with headers `language` and `resource`. **Needs manual work**, see [External script resources](#external-script-resources). |

The job type (`script`) and header names (`script`, `language`, `resultVariable`, `resource`) are converter properties. Change them if your worker expects different names.

## Camunda 7: Script Task

```xml
<bpmn:scriptTask id="calculateDiscount" scriptFormat="groovy" camunda:resultVariable="discount">
  <bpmn:script>
    def rate = customerType == 'VIP' ? 0.1 : 0.0
    execution.setVariable('discountRate', rate)
    orderTotal * rate
  </bpmn:script>
</bpmn:scriptTask>
```

## Camunda 8: Inline script with the Script Connector

The converter keeps the script task, sets job type `script`, and copies the script verbatim into the `script` header:

```xml
<bpmn:scriptTask id="calculateDiscount" scriptFormat="groovy">
  <bpmn:extensionElements>
    <zeebe:taskHeaders>
      <zeebe:header key="script" value="def rate = customerType == 'VIP' ? 0.1 : 0.0&#10;execution.setVariable('discountRate', rate)&#10;orderTotal * rate"/>
      <zeebe:header key="language" value="groovy"/>
      <zeebe:header key="resultVariable" value="discount"/>
    </zeebe:taskHeaders>
    <zeebe:taskDefinition type="script"/>
  </bpmn:extensionElements>
</bpmn:scriptTask>
```

A running Script Connector picks up jobs of type `script` with its legacy connector, so the model works without further changes. The script itself usually needs adjustments:

-   **No `execution` object.** All process variables visible to the job are available to the script by name (`customerType`, `orderTotal`). Replace `execution.getVariable('x')` with `x`. `execution.setVariable(...)`, `task`, and engine services are not available.
-   **Return values instead of setting variables.** The value of the last statement is the script result, and the connector runtime stores it in `resultVariable`. To set several variables, return a map and add a `resultExpression` header instead of `resultVariable`; the entries of the returned map are available in the expression by name.
-   **Limit the variables the script sees.** The legacy connector binds every variable visible to the job, including variables inherited from parent scopes. Input mappings only add local variables and do not hide inherited ones. If the scope holds large or sensitive data, switch to the [element template](#optional-switch-to-the-script-connector-element-template) and pass an explicit `context` to limit the variables supplied to the script. This is not an isolation guarantee: reused JSR-223 bindings may expose variables retained from earlier jobs, so do not rely on `context` alone to protect sensitive data.
-   **Errors.** An exception in the script fails the job and creates an incident once retries are used up. Use an `errorExpression` header if a script result should throw a BPMN error.

The adapted example sets both variables through a `resultExpression`:

```xml
<zeebe:taskHeaders>
  <zeebe:header key="script" value="def rate = customerType == 'VIP' ? 0.1 : 0.0&#10;[discount: orderTotal * rate, discountRate: rate]"/>
  <zeebe:header key="language" value="groovy"/>
  <zeebe:header key="resultExpression" value="={discount: discount, discountRate: discountRate}"/>
</zeebe:taskHeaders>
```

If an inline script grows beyond a few lines, move it to a resource file instead (see below).

## External script resources

Camunda 7 script tasks can reference a script file with `camunda:resource` (for example `classpath://scripts/discount.groovy` or `deployment://discount.groovy`). The converter copies this reference to a `resource` header, but **the legacy `script` connector only reads the `script` header** and fails with `Missing required custom header 'script'`.

Choose one of these options:

-   **Inline the script.** Copy the file content into a `script` header and delete the `resource` header. This works with the converter output as is.
-   **Use the Script Connector element template** and load the resource from the connector's classpath, file system, or a URL:

```xml
<bpmn:serviceTask id="calculateDiscount"
                  zeebe:modelerTemplate="io.camunda.community:script-connector"
                  zeebe:modelerTemplateVersion="1">
  <bpmn:extensionElements>
    <zeebe:taskDefinition type="io.camunda.community:script-connector:1"/>
    <zeebe:ioMapping>
      <zeebe:input source="resource" target="script.type"/>
      <zeebe:input source="classpath:scripts/discount.groovy" target="script.resource"/>
      <zeebe:input source="={customerType: customerType, orderTotal: orderTotal}" target="context"/>
    </zeebe:ioMapping>
    <zeebe:taskHeaders>
      <zeebe:header key="resultVariable" value="discount"/>
    </zeebe:taskHeaders>
  </bpmn:extensionElements>
</bpmn:serviceTask>
```

The language is detected from the file extension (`.groovy`, `.js`, `.kt`, `.mustache`). Prefix the resource with `classpath:` or `file:`; anything else is loaded as a URL. Camunda 8 has no `deployment://` resources, so put the file on the connector's classpath or file system instead.

`classpath:` refers to the classpath of the process running the connector. To load script files from your own project, embed the connector in your application (see [Embedded in your application](#embedded-in-your-application-jar-dependency)).

## Optional: switch to the Script Connector element template

The converted `script` job type relies on the Script Connector's legacy mode. For new or reworked models, prefer the [element template](https://github.com/camunda-community-hub/script-connector/blob/main/element-templates/script-connector.json) (`io.camunda.community:script-connector`). It provides a form in the Modeler, an explicit `context` that limits the variables supplied to a script, and support for script resources. This is not an isolation guarantee: the connector reuses JSR-223 engines and does not clear their bindings, so a script may still access variables retained from an earlier job on the same thread, even if they are omitted from its context. Do not rely on `context` alone to protect sensitive data. To migrate a converted task, apply the template in the Modeler, then copy the `script` header into **Script** and the `language` header into **Script Language**.

## Running the Script Connector

The connector has to run somewhere that can reach your Camunda 8 cluster. Pick one option:

### Standalone runtime

Run the prebuilt runtime as a separate process or container, configured like any [Camunda Spring Boot application](https://docs.camunda.io/docs/apis-tools/camunda-spring-boot-starter/getting-started/):

```bash
docker run \
  -e CAMUNDA_CLIENT_GRPCADDRESS=http://camunda:26500 \
  -e CAMUNDA_CLIENT_RESTADDRESS=http://camunda:8080 \
  ghcr.io/camunda-community-hub/script-connector/runtime:latest
```

This is the simplest option for inline scripts. It can only load resources that are packaged in the image or available on a mounted file system.

### Bundled in a connector runtime

If you already run a [Camunda connector runtime](https://docs.camunda.io/docs/self-managed/connectors-deployment/connectors-configuration/), add `script-connector-{VERSION}-shaded.jar` from the [releases](https://github.com/camunda-community-hub/script-connector/releases) to its classpath.

### Embedded in your application (JAR dependency)

If you migrate a Spring Boot process application anyway, you can run the connector in the same application. Script files under `src/main/resources` are then available as `classpath:` resources, and there is no extra runtime to operate:

```xml
<dependency>
  <groupId>io.camunda.connector</groupId>
  <artifactId>spring-boot-starter-camunda-connectors</artifactId>
  <version>${version.camunda-connectors}</version>
</dependency>
<dependency>
  <groupId>io.camunda.connectors.community</groupId>
  <artifactId>script-connector</artifactId>
  <version>${version.script-connector}</version>
</dependency>
```

For Kotlin scripts in a repackaged Spring Boot executable JAR, configure the Spring Boot Maven plugin to unpack `kotlin-compiler-embeddable`:

```xml
<build>
  <plugins>
    <plugin>
      <groupId>org.springframework.boot</groupId>
      <artifactId>spring-boot-maven-plugin</artifactId>
      <configuration>
        <requiresUnpack>
          <dependency>
            <groupId>org.jetbrains.kotlin</groupId>
            <artifactId>kotlin-compiler-embeddable</artifactId>
          </dependency>
        </requiresUnpack>
      </configuration>
    </plugin>
  </plugins>
</build>
```

This configuration is only needed when the application evaluates Kotlin scripts. See the [Script Connector runtime configuration](https://github.com/camunda-community-hub/script-connector/blob/105678fc43e64b037533430a4a05d19bcd71db8c/runtime/pom.xml#L33-L44).

The connectors starter discovers the Script Connector through its service-loader registration. Both the legacy `script` job type and the `io.camunda.community:script-connector:1` job type are served without extra code. Choose versions that match your Camunda 8 version; see the [Script Connector releases](https://github.com/camunda-community-hub/script-connector/releases).

If another Script Connector runtime is connected to the same cluster, both compete for the same jobs. Run only one of them unless you want to share the load.

## Scripts outside of script tasks

Scripts can also appear in Camunda 7 listeners, input/output mappings, and conditions. The Diagram Converter converts FEEL scripts in input/output mappings and reports a message for all other scripts. Convert those manually: conditions and mappings to FEEL, listeners to FEEL or a job worker.
