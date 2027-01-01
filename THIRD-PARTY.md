# Third-party libraries and their licences

Explorer Desktop itself is released under the [MIT License](LICENSE). The libraries below keep their own licences. This list was made on 1 January 2027 from the built application, so it includes libraries that other libraries bring in. It must be made again when versions change.

It is a technical inventory based on what each package declares, not legal advice.

## Summary of what is delivered

259 library entries: 160 Java, 49 .NET and 50 in the web pages. Two fonts come on top.

| Licence | Entries |
|---|---|
| Apache-2.0 | 138 |
| MIT | 105 |
| BSD-3-Clause | 6 |
| EPL-2.0 or LGPL-2.1-only | 2 |
| LGPL-2.1-or-later or Apache-2.0 | 2 |
| 0BSD | 2 |
| EPL-2.0 or GPL-2.0 with Classpath exception | 1 |
| CC0-1.0 or BSD-2-Clause | 1 |
| MIT-0 | 1 |
| Microsoft licence terms, not open source | 1 |

No library is available only under GPL, LGPL or AGPL.

## Points for the reviewer

| Library | What to know |
|---|---|
| `Microsoft.AnalysisServices.AdomdClient` | **Not open source.** [Microsoft's terms](https://go.microsoft.com/fwlink/?linkid=852895) let you install and use any number of copies. They allow passing copies to others only for code on Microsoft's REDIST list, and the package contains no such list. The terms also say the software may collect usage data, and that it may update itself. It is used only by the DAX function. |
| `logback-classic`, `logback-core` | EPL-2.0 or LGPL-2.1, as the user chooses. Used here under EPL-2.0, unchanged. |
| `jakarta.annotation-api` | EPL-2.0 or GPL-2.0 with the Classpath exception. Used here under EPL-2.0, unchanged. |
| `jna`, `jna-platform` | LGPL-2.1 or later, or Apache-2.0. Used here under Apache-2.0. |
| `HdrHistogram` | CC0-1.0 or BSD-2-Clause. Used here under BSD-2-Clause. |
| `duckdb_jdbc` | MIT. Contains the compiled DuckDB engine, which includes further open-source code that the package does not list separately. |
| `Microsoft.Identity.Client.NativeInterop` | The package declares MIT. It contains a compiled Microsoft library without public source. |
| `Microsoft.Azure.WebJobs.Host.Storage` | The licence link in the package no longer leads to a licence. MIT is taken from its [source repository](https://github.com/Azure/azure-webjobs-sdk). |
| `applicationinsights-agent` | MIT. One file that contains OpenTelemetry and other libraries, mostly under Apache-2.0. Their licences and notices are inside it, in `META-INF/licenses`. Only used in Azure. |
| Noto Sans fonts | [SIL Open Font License 1.1](documents/src/main/resources/com/explorerdesktop/documents/NotoSans-LICENSE.txt). May be delivered with software, but not sold by themselves. |

The MIT, BSD and Apache licences ask that their notices go along with every copy. The Java and .NET packages are delivered unchanged. The web build collects the notices of its libraries, and the server delivers them with the pages at `/3rdpartylicenses.txt`.

## Java

| Library | Version | Licence | Used in |
|---|---|---|---|
| `ch.qos.logback:logback-classic` | 1.6.8 | EPL-2.0 or LGPL-2.1-only | Server |
| `ch.qos.logback:logback-core` | 1.6.8 | EPL-2.0 or LGPL-2.1-only | Server |
| `com.azure:azure-core` | 1.62.0 | MIT | Server, Functions |
| `com.azure:azure-core-http-netty` | 1.18.0 | MIT | Server, Functions |
| `com.azure:azure-identity` | 1.19.1 | MIT | Server, Functions |
| `com.azure:azure-json` | 1.5.1 | MIT | Server, Functions |
| `com.azure:azure-storage-blob` | 12.37.3 | MIT | Server, Functions |
| `com.azure:azure-storage-common` | 12.36.3 | MIT | Server, Functions |
| `com.azure:azure-storage-internal-avro` | 12.22.3 | MIT | Server, Functions |
| `com.azure:azure-storage-queue` | 12.32.3 | MIT | Server, Functions |
| `com.azure:azure-xml` | 1.2.1 | MIT | Server, Functions |
| `com.fasterxml.jackson.core:jackson-annotations` | 2.21 | Apache-2.0 | Server, Functions, Script runner |
| `com.fasterxml.jackson.core:jackson-core` | 2.21.9 | Apache-2.0 | Server, Functions |
| `com.fasterxml.jackson.core:jackson-databind` | 2.21.9 | Apache-2.0 | Server, Functions |
| `com.fasterxml.jackson.datatype:jackson-datatype-jsr310` | 2.21.9 | Apache-2.0 | Server, Functions |
| `com.fasterxml:classmate` | 1.8.0 | Apache-2.0 | Server |
| `com.github.rzymek:opczip` | 1.2.0 | Apache-2.0 | Server |
| `com.github.virtuald:curvesapi` | 1.08 | BSD-3-Clause | Server, Functions |
| `com.google.android:annotations` | 4.1.1.4 | Apache-2.0 | Functions |
| `com.google.api.grpc:proto-google-common-protos` | 2.64.1 | Apache-2.0 | Functions |
| `com.google.code.findbugs:jsr305` | 3.0.2 | Apache-2.0 | Functions |
| `com.google.code.gson:gson` | 2.14.0 | Apache-2.0 | Functions |
| `com.google.errorprone:error_prone_annotations` | 2.18.0 | Apache-2.0 | Functions |
| `com.google.guava:failureaccess` | 1.0.3 | Apache-2.0 | Functions |
| `com.google.guava:guava` | 33.8.0-jre | Apache-2.0 | Functions |
| `com.google.guava:listenablefuture` | 9999.0-empty-to-avoid-conflict-with-guava | Apache-2.0 | Functions |
| `com.google.j2objc:j2objc-annotations` | 3.1 | Apache-2.0 | Functions |
| `com.google.protobuf:protobuf-java` | 4.36.2 | BSD-3-Clause | Functions |
| `com.google.protobuf:protobuf-java-util` | 4.36.2 | BSD-3-Clause | Functions |
| `com.microsoft.azure.functions:azure-functions-java-library` | 3.3.0 | MIT | Functions |
| `com.microsoft.azure:applicationinsights-agent` | 3.7.11 | MIT | Server |
| `com.microsoft.azure:msal4j` | 1.26.0 | MIT | Server, Functions |
| `com.microsoft.azure:msal4j-persistence-extension` | 1.3.0 | MIT | Server, Functions |
| `com.microsoft.sqlserver:mssql-jdbc` | 13.6.3.jre11 | MIT | Server, Functions |
| `com.microsoft:durabletask-azure-functions` | 1.11.0 | MIT | Functions |
| `com.microsoft:durabletask-client` | 1.11.0 | MIT | Functions |
| `com.nimbusds:nimbus-jose-jwt` | 10.9.1 | Apache-2.0 | Server |
| `com.zaxxer:HikariCP` | 7.1.0 | Apache-2.0 | Server, Functions |
| `com.zaxxer:SparseBitSet` | 1.3 | Apache-2.0 | Server, Functions |
| `commons-codec:commons-codec` | 1.22.1 | Apache-2.0 | Server, Functions |
| `commons-io:commons-io` | 2.22.0 | Apache-2.0 | Server, Functions |
| `commons-logging:commons-logging` | 1.4.0 | Apache-2.0 | Server, Functions |
| `io.grpc:grpc-api` | 1.84.1 | Apache-2.0 | Functions |
| `io.grpc:grpc-context` | 1.84.1 | Apache-2.0 | Functions |
| `io.grpc:grpc-core` | 1.84.1 | Apache-2.0 | Functions |
| `io.grpc:grpc-netty-shaded` | 1.84.1 | Apache-2.0 | Functions |
| `io.grpc:grpc-protobuf` | 1.84.1 | Apache-2.0 | Functions |
| `io.grpc:grpc-protobuf-lite` | 1.84.1 | Apache-2.0 | Functions |
| `io.grpc:grpc-stub` | 1.84.1 | Apache-2.0 | Functions |
| `io.grpc:grpc-util` | 1.84.1 | Apache-2.0 | Functions |
| `io.micrometer:micrometer-commons` | 1.18.1 | Apache-2.0 | Server |
| `io.micrometer:micrometer-core` | 1.18.1 | Apache-2.0 | Server |
| `io.micrometer:micrometer-jakarta9` | 1.18.1 | Apache-2.0 | Server |
| `io.micrometer:micrometer-observation` | 1.18.1 | Apache-2.0 | Server |
| `io.netty:netty-buffer` | 4.2.22.Final | Apache-2.0 | Server, Functions |
| `io.netty:netty-codec-base` | 4.2.22.Final | Apache-2.0 | Server, Functions |
| `io.netty:netty-codec-classes-quic` | 4.2.22.Final | Apache-2.0 | Server, Functions |
| `io.netty:netty-codec-compression` | 4.2.22.Final | Apache-2.0 | Server, Functions |
| `io.netty:netty-codec-dns` | 4.2.22.Final | Apache-2.0 | Server, Functions |
| `io.netty:netty-codec-http` | 4.2.22.Final | Apache-2.0 | Server, Functions |
| `io.netty:netty-codec-http2` | 4.2.22.Final | Apache-2.0 | Server, Functions |
| `io.netty:netty-codec-http3` | 4.2.22.Final | Apache-2.0 | Server, Functions |
| `io.netty:netty-codec-native-quic` | 4.2.22.Final | Apache-2.0 | Server, Functions |
| `io.netty:netty-codec-socks` | 4.2.22.Final | Apache-2.0 | Server, Functions |
| `io.netty:netty-common` | 4.2.22.Final | Apache-2.0 | Server, Functions |
| `io.netty:netty-handler` | 4.2.22.Final | Apache-2.0 | Server, Functions |
| `io.netty:netty-handler-proxy` | 4.2.22.Final | Apache-2.0 | Server, Functions |
| `io.netty:netty-resolver` | 4.2.22.Final | Apache-2.0 | Server, Functions |
| `io.netty:netty-resolver-dns` | 4.2.22.Final | Apache-2.0 | Server, Functions |
| `io.netty:netty-resolver-dns-classes-macos` | 4.2.22.Final | Apache-2.0 | Server, Functions |
| `io.netty:netty-resolver-dns-native-macos` | 4.2.22.Final | Apache-2.0 | Server, Functions |
| `io.netty:netty-tcnative-boringssl-static` | 2.0.86.Final | Apache-2.0 | Server, Functions |
| `io.netty:netty-tcnative-classes` | 2.0.86.Final | Apache-2.0 | Server, Functions |
| `io.netty:netty-transport` | 4.2.22.Final | Apache-2.0 | Server, Functions |
| `io.netty:netty-transport-classes-epoll` | 4.2.22.Final | Apache-2.0 | Server, Functions |
| `io.netty:netty-transport-classes-kqueue` | 4.2.22.Final | Apache-2.0 | Server, Functions |
| `io.netty:netty-transport-native-epoll` | 4.2.22.Final | Apache-2.0 | Server, Functions |
| `io.netty:netty-transport-native-kqueue` | 4.2.22.Final | Apache-2.0 | Server, Functions |
| `io.netty:netty-transport-native-unix-common` | 4.2.22.Final | Apache-2.0 | Server, Functions |
| `io.opentelemetry:opentelemetry-api` | 1.68.0 | Apache-2.0 | Functions |
| `io.opentelemetry:opentelemetry-common` | 1.68.0 | Apache-2.0 | Functions |
| `io.opentelemetry:opentelemetry-context` | 1.68.0 | Apache-2.0 | Functions |
| `io.perfmark:perfmark-api` | 0.27.0 | Apache-2.0 | Functions |
| `io.projectreactor.netty:reactor-netty-core` | 1.4.1 | Apache-2.0 | Server, Functions |
| `io.projectreactor.netty:reactor-netty-http` | 1.4.1 | Apache-2.0 | Server, Functions |
| `io.projectreactor:reactor-core` | 3.9.1 | Apache-2.0 | Server, Functions |
| `jakarta.annotation:jakarta.annotation-api` | 3.0.0 | EPL-2.0 or GPL-2.0 with Classpath exception | Server |
| `jakarta.validation:jakarta.validation-api` | 3.1.1 | Apache-2.0 | Server |
| `net.java.dev.jna:jna` | 5.13.0 | LGPL-2.1-or-later or Apache-2.0 | Server, Functions |
| `net.java.dev.jna:jna-platform` | 5.17.0 | LGPL-2.1-or-later or Apache-2.0 | Server, Functions |
| `org.apache.commons:commons-collections4` | 4.6.0 | Apache-2.0 | Server, Functions |
| `org.apache.commons:commons-compress` | 1.28.0 | Apache-2.0 | Server, Functions |
| `org.apache.commons:commons-lang3` | 3.21.0 | Apache-2.0 | Server, Functions |
| `org.apache.commons:commons-math3` | 3.6.1 | Apache-2.0 | Server, Functions |
| `org.apache.groovy:groovy` | 6.0.2 | Apache-2.0 | Script runner |
| `org.apache.logging.log4j:log4j-api` | 2.26.1 | Apache-2.0 | Server, Functions |
| `org.apache.logging.log4j:log4j-to-slf4j` | 2.26.1 | Apache-2.0 | Server |
| `org.apache.pdfbox:fontbox` | 3.0.8 | Apache-2.0 | Server, Functions |
| `org.apache.pdfbox:pdfbox` | 3.0.8 | Apache-2.0 | Server, Functions |
| `org.apache.pdfbox:pdfbox-io` | 3.0.8 | Apache-2.0 | Server, Functions |
| `org.apache.poi:poi` | 6.0.1 | Apache-2.0 | Server, Functions |
| `org.apache.poi:poi-ooxml` | 6.0.1 | Apache-2.0 | Server, Functions |
| `org.apache.poi:poi-ooxml-lite` | 6.0.1 | Apache-2.0 | Server, Functions |
| `org.apache.tomcat.embed:tomcat-embed-core` | 11.0.30 | Apache-2.0 | Server |
| `org.apache.tomcat.embed:tomcat-embed-el` | 11.0.30 | Apache-2.0 | Server |
| `org.apache.tomcat.embed:tomcat-embed-websocket` | 11.0.30 | Apache-2.0 | Server |
| `org.apache.xmlbeans:xmlbeans` | 5.4.1 | Apache-2.0 | Server, Functions |
| `org.codehaus.mojo:animal-sniffer-annotations` | 1.27 | MIT | Functions |
| `org.dhatim:fastexcel` | 0.20.4 | Apache-2.0 | Server |
| `org.duckdb:duckdb_jdbc` | 2.0.1.0 | MIT | Server, Functions, Script runner |
| `org.flywaydb:flyway-core` | 12.11.0 | Apache-2.0 | Server |
| `org.flywaydb:flyway-sqlserver` | 12.11.0 | Apache-2.0 | Server |
| `org.hdrhistogram:HdrHistogram` | 2.2.2 | CC0-1.0 or BSD-2-Clause | Server |
| `org.hibernate.validator:hibernate-validator` | 9.1.6.Final | Apache-2.0 | Server |
| `org.jboss.logging:jboss-logging` | 3.6.3.Final | Apache-2.0 | Server |
| `org.jspecify:jspecify` | 1.0.1 | Apache-2.0 | Server, Functions |
| `org.reactivestreams:reactive-streams` | 1.0.4 | MIT-0 | Server, Functions |
| `org.slf4j:jul-to-slf4j` | 2.0.20 | MIT | Server |
| `org.slf4j:slf4j-api` | 2.0.20 | MIT | Server, Functions |
| `org.springframework.boot:spring-boot` | 4.2.1 | Apache-2.0 | Server |
| `org.springframework.boot:spring-boot-actuator` | 4.2.1 | Apache-2.0 | Server |
| `org.springframework.boot:spring-boot-actuator-autoconfigure` | 4.2.1 | Apache-2.0 | Server |
| `org.springframework.boot:spring-boot-autoconfigure` | 4.2.1 | Apache-2.0 | Server |
| `org.springframework.boot:spring-boot-flyway` | 4.2.1 | Apache-2.0 | Server |
| `org.springframework.boot:spring-boot-health` | 4.2.1 | Apache-2.0 | Server |
| `org.springframework.boot:spring-boot-http-converter` | 4.2.1 | Apache-2.0 | Server |
| `org.springframework.boot:spring-boot-jackson` | 4.2.1 | Apache-2.0 | Server |
| `org.springframework.boot:spring-boot-jarmode-tools` | 4.2.1 | Apache-2.0 | Server |
| `org.springframework.boot:spring-boot-jdbc` | 4.2.1 | Apache-2.0 | Server |
| `org.springframework.boot:spring-boot-micrometer-metrics` | 4.2.1 | Apache-2.0 | Server |
| `org.springframework.boot:spring-boot-micrometer-observation` | 4.2.1 | Apache-2.0 | Server |
| `org.springframework.boot:spring-boot-persistence` | 4.2.1 | Apache-2.0 | Server |
| `org.springframework.boot:spring-boot-security` | 4.2.1 | Apache-2.0 | Server |
| `org.springframework.boot:spring-boot-security-oauth2-resource-server` | 4.2.1 | Apache-2.0 | Server |
| `org.springframework.boot:spring-boot-servlet` | 4.2.1 | Apache-2.0 | Server |
| `org.springframework.boot:spring-boot-sql` | 4.2.1 | Apache-2.0 | Server |
| `org.springframework.boot:spring-boot-tomcat` | 4.2.1 | Apache-2.0 | Server |
| `org.springframework.boot:spring-boot-transaction` | 4.2.1 | Apache-2.0 | Server |
| `org.springframework.boot:spring-boot-validation` | 4.2.1 | Apache-2.0 | Server |
| `org.springframework.boot:spring-boot-web-server` | 4.2.1 | Apache-2.0 | Server |
| `org.springframework.boot:spring-boot-webmvc` | 4.2.1 | Apache-2.0 | Server |
| `org.springframework.security:spring-security-config` | 7.2.1 | Apache-2.0 | Server |
| `org.springframework.security:spring-security-core` | 7.2.1 | Apache-2.0 | Server |
| `org.springframework.security:spring-security-crypto` | 7.2.1 | Apache-2.0 | Server |
| `org.springframework.security:spring-security-oauth2-core` | 7.2.1 | Apache-2.0 | Server |
| `org.springframework.security:spring-security-oauth2-jose` | 7.2.1 | Apache-2.0 | Server |
| `org.springframework.security:spring-security-oauth2-resource-server` | 7.2.1 | Apache-2.0 | Server |
| `org.springframework.security:spring-security-web` | 7.2.1 | Apache-2.0 | Server |
| `org.springframework:spring-aop` | 7.1.1 | Apache-2.0 | Server |
| `org.springframework:spring-beans` | 7.1.1 | Apache-2.0 | Server |
| `org.springframework:spring-context` | 7.1.1 | Apache-2.0 | Server |
| `org.springframework:spring-core` | 7.1.1 | Apache-2.0 | Server |
| `org.springframework:spring-expression` | 7.1.1 | Apache-2.0 | Server |
| `org.springframework:spring-jdbc` | 7.1.1 | Apache-2.0 | Server |
| `org.springframework:spring-tx` | 7.1.1 | Apache-2.0 | Server |
| `org.springframework:spring-web` | 7.1.1 | Apache-2.0 | Server |
| `org.springframework:spring-webmvc` | 7.1.1 | Apache-2.0 | Server |
| `org.yaml:snakeyaml` | 2.7 | Apache-2.0 | Server |
| `tools.jackson.core:jackson-core` | 3.1.9 | Apache-2.0 | Server, Functions, Script runner |
| `tools.jackson.core:jackson-databind` | 3.1.9 | Apache-2.0 | Server, Functions, Script runner |

## .NET (DAX function)

| Library | Version | Licence | Used in |
|---|---|---|---|
| `Apache.Arrow` | 22.1.0 | Apache-2.0 | Function |
| `Azure.Core` | 1.60.0 | MIT | Function |
| `Azure.Core` | 1.53.0 | MIT | Functions host extension |
| `Azure.Identity` | 1.21.0 | MIT | Function |
| `Azure.Storage.Blobs` | 12.30.2 | MIT | Function |
| `Azure.Storage.Common` | 12.29.1 | MIT | Function |
| `Azure.Storage.Common` | 12.25.0 | MIT | Functions host extension |
| `Azure.Storage.Queues` | 12.28.2 | MIT | Function |
| `Azure.Storage.Queues` | 12.24.0 | MIT | Functions host extension |
| `CommunityToolkit.HighPerformance` | 8.4.2 | MIT | Function |
| `Google.Protobuf` | 3.28.0 | BSD-3-Clause | Function |
| `Grpc.Core.Api` | 2.65.0 | Apache-2.0 | Function |
| `Grpc.Net.Client` | 2.65.0 | Apache-2.0 | Function |
| `Grpc.Net.ClientFactory` | 2.65.0 | Apache-2.0 | Function |
| `Grpc.Net.Common` | 2.65.0 | Apache-2.0 | Function |
| `K4os.Compression.LZ4` | 1.3.8 | MIT | Function |
| `Microsoft.AnalysisServices.AdomdClient` | 19.120.4 | Microsoft licence terms, not open source | Function |
| `Microsoft.Azure.Functions.Worker` | 2.52.0 | MIT | Function |
| `Microsoft.Azure.Functions.Worker.Core` | 2.52.0 | MIT | Function |
| `Microsoft.Azure.Functions.Worker.Extensions.Abstractions` | 1.3.0 | MIT | Function |
| `Microsoft.Azure.Functions.Worker.Extensions.Storage.Queues` | 5.5.6 | MIT | Function |
| `Microsoft.Azure.Functions.Worker.Grpc` | 2.52.0 | MIT | Function |
| `Microsoft.Azure.WebJobs.Extensions.Storage.Queues` | 5.3.10 | MIT | Functions host extension |
| `Microsoft.Azure.WebJobs.Host.Storage` | 3.0.14 | MIT | Functions host extension |
| `Microsoft.Bcl.AsyncInterfaces` | 10.0.9 | MIT | Function |
| `Microsoft.Bcl.AsyncInterfaces` | 10.0.3 | MIT | Functions host extension |
| `Microsoft.Extensions.Azure` | 1.14.0 | MIT | Functions host extension |
| `Microsoft.Extensions.Diagnostics` | 10.0.10 | MIT | Functions host extension |
| `Microsoft.Extensions.Diagnostics.Abstractions` | 10.0.10 | MIT | Functions host extension |
| `Microsoft.Identity.Client` | 4.84.2 | MIT | Function |
| `Microsoft.Identity.Client` | 4.83.1 | MIT | Functions host extension |
| `Microsoft.Identity.Client.Broker` | 4.83.3 | MIT | Function |
| `Microsoft.Identity.Client.Extensions.Msal` | 4.84.2 | MIT | Function |
| `Microsoft.Identity.Client.Extensions.Msal` | 4.83.1 | MIT | Functions host extension |
| `Microsoft.Identity.Client.NativeInterop` | 0.20.4 | MIT | Function |
| `Microsoft.IdentityModel.Abstractions` | 8.14.0 | MIT | Both |
| `Microsoft.IO.RecyclableMemoryStream` | 3.0.1 | MIT | Function |
| `Parquet.Net` | 6.1.0 | MIT | Function |
| `Snappier` | 1.3.1 | BSD-3-Clause | Function |
| `System.ClientModel` | 1.14.0 | MIT | Function |
| `System.ClientModel` | 1.10.0 | MIT | Functions host extension |
| `System.Diagnostics.EventLog` | 10.0.10 | MIT | Functions host extension |
| `System.IO.Hashing` | 10.0.9 | MIT | Function |
| `System.IO.Hashing` | 8.0.0 | MIT | Functions host extension |
| `System.Memory.Data` | 10.0.9 | MIT | Function |
| `System.Security.Cryptography.ProtectedData` | 4.5.0 | MIT | Both |
| `System.Text.Encodings.Web` | 10.0.16 | MIT | Functions host extension |
| `WindowsAzure.Storage` | 9.3.1 | Apache-2.0 | Functions host extension |
| `ZstdSharp.Port` | 0.8.8 | MIT | Function |

## Web pages

| Library | Version | Licence |
|---|---|---|
| `@angular/cdk` | 22.3.6 | MIT |
| `@angular/common` | 22.3.4 | MIT |
| `@angular/core` | 22.3.4 | MIT |
| `@angular/forms` | 22.3.4 | MIT |
| `@angular/material` | 22.3.6 | MIT |
| `@angular/platform-browser` | 22.3.4 | MIT |
| `@angular/router` | 22.3.4 | MIT |
| `@azure/msal-browser` | 5.32.0 | MIT |
| `@azure/msal-common` | 16.18.1 | MIT |
| `@tiptap/core` | 3.35.4 | MIT |
| `@tiptap/extension-blockquote` | 3.35.4 | MIT |
| `@tiptap/extension-bold` | 3.35.4 | MIT |
| `@tiptap/extension-code` | 3.35.4 | MIT |
| `@tiptap/extension-code-block` | 3.35.4 | MIT |
| `@tiptap/extension-details` | 3.35.4 | MIT |
| `@tiptap/extension-document` | 3.35.4 | MIT |
| `@tiptap/extension-hard-break` | 3.35.4 | MIT |
| `@tiptap/extension-heading` | 3.35.4 | MIT |
| `@tiptap/extension-highlight` | 3.35.4 | MIT |
| `@tiptap/extension-horizontal-rule` | 3.35.4 | MIT |
| `@tiptap/extension-italic` | 3.35.4 | MIT |
| `@tiptap/extension-link` | 3.35.4 | MIT |
| `@tiptap/extension-list` | 3.35.4 | MIT |
| `@tiptap/extension-paragraph` | 3.35.4 | MIT |
| `@tiptap/extension-strike` | 3.35.4 | MIT |
| `@tiptap/extension-table` | 3.35.4 | MIT |
| `@tiptap/extension-text` | 3.35.4 | MIT |
| `@tiptap/extension-underline` | 3.35.4 | MIT |
| `@tiptap/extensions` | 3.35.4 | MIT |
| `@tiptap/starter-kit` | 3.35.4 | MIT |
| `echarts` | 6.1.0 | Apache-2.0 |
| `linkifyjs` | 4.4.0 | MIT |
| `orderedmap` | 2.1.1 | MIT |
| `prosemirror-commands` | 1.7.3 | MIT |
| `prosemirror-dropcursor` | 1.8.4 | MIT |
| `prosemirror-gapcursor` | 1.4.1 | MIT |
| `prosemirror-history` | 1.5.3 | MIT |
| `prosemirror-keymap` | 1.2.3 | MIT |
| `prosemirror-model` | 1.26.0 | MIT |
| `prosemirror-schema-list` | 1.6.1 | MIT |
| `prosemirror-state` | 1.4.4 | MIT |
| `prosemirror-tables` | 1.8.5 | MIT |
| `prosemirror-transform` | 1.14.0 | MIT |
| `prosemirror-view` | 1.46.0 | MIT |
| `rope-sequence` | 1.3.4 | MIT |
| `rxjs` | 7.8.2 | Apache-2.0 |
| `tslib` | 2.3.0 | 0BSD |
| `tslib` | 2.9.1 | 0BSD |
| `w3c-keyname` | 2.2.8 | MIT |
| `zrender` | 6.1.0 | BSD-3-Clause |

## Base images

These come from Microsoft and contain an operating system with many packages of its own, some under GPL or LGPL. Those packages are not listed here. A scan of the images, for example with Trivy, lists them.

| Image | Used for | Main content |
|---|---|---|
| `mcr.microsoft.com/openjdk/jdk:25-distroless` | Server, script runner | Microsoft Build of OpenJDK, GPL-2.0 with Classpath exception |
| `mcr.microsoft.com/azurelinux/base/core:3.0` | C++ libraries for the two images above | `libstdc++` and `libgcc`, GPL-3.0 with GCC Runtime Library Exception |
| `mcr.microsoft.com/azure-functions/java:4-java25` | Functions | Azure Functions host (MIT) and OpenJDK |
| `mcr.microsoft.com/azure-functions/dotnet-isolated:4-dotnet-isolated10.0` | DAX function | Azure Functions host and .NET (both MIT) |

## Only for building, testing and local use

None of this is delivered with the application.

### Java

| Library | Version | Licence |
|---|---|---|
| `com.github.docker-java:docker-java-api` | 3.7.1 | Apache-2.0 |
| `com.github.docker-java:docker-java-transport` | 3.7.1 | Apache-2.0 |
| `com.github.docker-java:docker-java-transport-zerodep` | 3.7.1 | Apache-2.0 |
| `com.jayway.jsonpath:json-path` | 3.0.0 | Apache-2.0 |
| `com.vaadin.external.google:android-json` | 0.0.20131108.vaadin1 | Apache-2.0 |
| `commons-io:commons-io` | 2.20.0 | Apache-2.0 |
| `jakarta.activation:jakarta.activation-api` | 2.1.4 | BSD-3-Clause |
| `jakarta.xml.bind:jakarta.xml.bind-api` | 4.0.5 | BSD-3-Clause |
| `net.bytebuddy:byte-buddy` | 1.18.17 | Apache-2.0 |
| `net.bytebuddy:byte-buddy-agent` | 1.18.17 | Apache-2.0 |
| `net.minidev:accessors-smart` | 2.6.1 | Apache-2.0 |
| `net.minidev:json-smart` | 2.6.1 | Apache-2.0 |
| `org.apache.groovy:groovy` | 5.1.4 | Apache-2.0 |
| `org.apiguardian:apiguardian-api` | 1.1.2 | Apache-2.0 |
| `org.assertj:assertj-core` | 3.27.7 | Apache-2.0 |
| `org.awaitility:awaitility` | 4.3.0 | Apache-2.0 |
| `org.hamcrest:hamcrest` | 3.0 | BSD-3-Clause |
| `org.jetbrains:annotations` | 17.0.0 | Apache-2.0 |
| `org.junit.jupiter:junit-jupiter` | 6.1.3 | EPL-2.0 |
| `org.junit.jupiter:junit-jupiter-api` | 6.1.3 | EPL-2.0 |
| `org.junit.jupiter:junit-jupiter-engine` | 6.1.3 | EPL-2.0 |
| `org.junit.jupiter:junit-jupiter-params` | 6.1.3 | EPL-2.0 |
| `org.junit.platform:junit-platform-commons` | 6.1.3 | EPL-2.0 |
| `org.junit.platform:junit-platform-engine` | 6.1.3 | EPL-2.0 |
| `org.mockito:mockito-core` | 5.24.0 | MIT |
| `org.mockito:mockito-junit-jupiter` | 5.24.0 | MIT |
| `org.objenesis:objenesis` | 3.3 | Apache-2.0 |
| `org.opentest4j:opentest4j` | 1.3.0 | Apache-2.0 |
| `org.ow2.asm:asm` | 9.11.1 | BSD-3-Clause |
| `org.rnorth.duct-tape:duct-tape` | 1.0.8 | MIT |
| `org.skyscreamer:jsonassert` | 1.5.3 | Apache-2.0 |
| `org.springframework:spring-test` | 7.1.1 | Apache-2.0 |
| `org.springframework.boot:spring-boot-resttestclient` | 4.2.1 | Apache-2.0 |
| `org.springframework.boot:spring-boot-security-test` | 4.2.1 | Apache-2.0 |
| `org.springframework.boot:spring-boot-starter-jackson-test` | 4.2.1 | Apache-2.0 |
| `org.springframework.boot:spring-boot-starter-security-test` | 4.2.1 | Apache-2.0 |
| `org.springframework.boot:spring-boot-starter-test` | 4.2.1 | Apache-2.0 |
| `org.springframework.boot:spring-boot-starter-webmvc-test` | 4.2.1 | Apache-2.0 |
| `org.springframework.boot:spring-boot-test` | 4.2.1 | Apache-2.0 |
| `org.springframework.boot:spring-boot-test-autoconfigure` | 4.2.1 | Apache-2.0 |
| `org.springframework.boot:spring-boot-webmvc-test` | 4.2.1 | Apache-2.0 |
| `org.springframework.security:spring-security-test` | 7.2.1 | Apache-2.0 |
| `org.testcontainers:testcontainers` | 2.0.5 | MIT |
| `org.testcontainers:testcontainers-database-commons` | 2.0.5 | MIT |
| `org.testcontainers:testcontainers-jdbc` | 2.0.5 | MIT |
| `org.testcontainers:testcontainers-mssqlserver` | 2.0.5 | MIT |
| `org.xmlunit:xmlunit-core` | 2.14.0 | Apache-2.0 |

### .NET

| Library | Version | Licence |
|---|---|---|
| `coverlet.collector` | 6.0.4 | MIT |
| `Microsoft.Azure.Functions.Worker.Sdk` | 2.1.0 | MIT |
| `Microsoft.Azure.Functions.Worker.Sdk.Analyzers` | 1.2.2 | MIT |
| `Microsoft.Azure.Functions.Worker.Sdk.Generators` | 1.4.0 | MIT |
| `Microsoft.CodeCoverage` | 18.13.0 | MIT |
| `Microsoft.Extensions.Configuration` | 10.0.0 | MIT |
| `Microsoft.Extensions.Configuration.Abstractions` | 10.0.9 | MIT |
| `Microsoft.Extensions.Configuration.Binder` | 10.0.0 | MIT |
| `Microsoft.Extensions.Configuration.CommandLine` | 10.0.0 | MIT |
| `Microsoft.Extensions.Configuration.EnvironmentVariables` | 10.0.0 | MIT |
| `Microsoft.Extensions.Configuration.FileExtensions` | 10.0.0 | MIT |
| `Microsoft.Extensions.Configuration.Json` | 10.0.0 | MIT |
| `Microsoft.Extensions.Configuration.UserSecrets` | 10.0.0 | MIT |
| `Microsoft.Extensions.DependencyInjection` | 10.0.0 | MIT |
| `Microsoft.Extensions.DependencyInjection.Abstractions` | 10.0.9 | MIT |
| `Microsoft.Extensions.Diagnostics` | 10.0.0 | MIT |
| `Microsoft.Extensions.Diagnostics.Abstractions` | 10.0.9 | MIT |
| `Microsoft.Extensions.FileProviders.Abstractions` | 10.0.9 | MIT |
| `Microsoft.Extensions.FileProviders.Physical` | 10.0.0 | MIT |
| `Microsoft.Extensions.FileSystemGlobbing` | 10.0.0 | MIT |
| `Microsoft.Extensions.Hosting` | 10.0.0 | MIT |
| `Microsoft.Extensions.Hosting.Abstractions` | 10.0.9 | MIT |
| `Microsoft.Extensions.Http` | 6.0.0 | MIT |
| `Microsoft.Extensions.Logging` | 10.0.0 | MIT |
| `Microsoft.Extensions.Logging.Abstractions` | 10.0.9 | MIT |
| `Microsoft.Extensions.Logging.Configuration` | 10.0.0 | MIT |
| `Microsoft.Extensions.Logging.Console` | 10.0.0 | MIT |
| `Microsoft.Extensions.Logging.Debug` | 10.0.0 | MIT |
| `Microsoft.Extensions.Logging.EventLog` | 10.0.0 | MIT |
| `Microsoft.Extensions.Logging.EventSource` | 10.0.0 | MIT |
| `Microsoft.Extensions.Options` | 10.0.9 | MIT |
| `Microsoft.Extensions.Options.ConfigurationExtensions` | 10.0.0 | MIT |
| `Microsoft.Extensions.Primitives` | 10.0.9 | MIT |
| `Microsoft.NET.Test.Sdk` | 18.13.0 | MIT |
| `Microsoft.TestPlatform.ObjectModel` | 18.13.0 | MIT |
| `Microsoft.TestPlatform.TestHost` | 18.13.0 | MIT |
| `System.Diagnostics.EventLog` | 10.0.0 | MIT |
| `xunit` | 2.9.3 | Apache-2.0 |
| `xunit.abstractions` | 2.0.3 | Apache-2.0 |
| `xunit.analyzers` | 1.18.0 | Apache-2.0 |
| `xunit.assert` | 2.9.3 | Apache-2.0 |
| `xunit.core` | 2.9.3 | Apache-2.0 |
| `xunit.extensibility.core` | 2.9.3 | Apache-2.0 |
| `xunit.extensibility.execution` | 2.9.3 | Apache-2.0 |
| `xunit.runner.visualstudio` | 4.0.2 | Apache-2.0 |

### Web

Installed with the application's libraries, but not part of the built pages:

| Library | Version | Licence |
|---|---|---|
| `@angular/compiler` | 22.3.4 | MIT |
| `@standard-schema/spec` | 1.1.0 | MIT |
| `@tiptap/extension-bullet-list` | 3.35.4 | MIT |
| `@tiptap/extension-dropcursor` | 3.35.4 | MIT |
| `@tiptap/extension-gapcursor` | 3.35.4 | MIT |
| `@tiptap/extension-list-item` | 3.35.4 | MIT |
| `@tiptap/extension-list-keymap` | 3.35.4 | MIT |
| `@tiptap/extension-ordered-list` | 3.35.4 | MIT |
| `@tiptap/extension-text-style` | 3.35.4 | MIT |
| `@tiptap/pm` | 3.35.4 | MIT |
| `entities` | 9.0.0 | BSD-2-Clause |
| `parse5` | 8.1.1 | MIT |
| `prosemirror-changeset` | 2.5.1 | MIT |
| `prosemirror-inputrules` | 1.7.0 | MIT |
| `zod` | 4.6.7 | MIT |

Build and test tools chosen directly:

| Library | Version | Licence |
|---|---|---|
| `@angular/build` | 22.3.2 | MIT |
| `@angular/cli` | 22.3.2 | MIT |
| `@angular/compiler-cli` | 22.3.4 | MIT |
| `@eslint/js` | 10.0.1 | MIT |
| `@vitest/coverage-v8` | 5.1.2 | MIT |
| `angular-eslint` | 22.9.0 | MIT |
| `eslint` | 10.17.0 | MIT |
| `jsdom` | 31.3.0 | MIT |
| `typescript` | 6.0.3 | Apache-2.0 |
| `typescript-eslint` | 8.79.0 | MIT |
| `vitest` | 5.1.2 | MIT |

These tools bring in more packages. All 552 together, by licence: MIT 467, Apache-2.0 27, ISC 20, BSD-2-Clause 15, MPL-2.0 12, BSD-3-Clause 6, BlueOak-1.0.0 3, (Apache-2.0 AND BSD-3-Clause) 1, CC-BY-4.0 1. The MPL-2.0 ones are all `lightningcss`, and the CC-BY-4.0 one is `caniuse-lite`. `web/package-lock.json` names every package with its licence.

### Local containers

| Image | Licence |
|---|---|
| `mcr.microsoft.com/mssql/server` | Microsoft licence terms. Runs here as the free Developer edition, which must not be used in production |
| `mcr.microsoft.com/azure-storage/azurite` | MIT |
| `curlimages/curl` | curl licence (MIT style) |

The exact versions are in `docker-compose.yml`. Tools that only build and check the application are in `local/Dockerfile`, with Playwright (Apache-2.0) for the browser. They are not delivered.
