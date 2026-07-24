# Architecture: Gitea Artifact Manager Plugin

## High-Level Design
The Gitea Artifact Manager Plugin acts as a bridge between the Jenkins pipeline artifact lifecycle and the Gitea Generic Package Registry. Instead of writing files to the Jenkins controller's disk (the default behavior), this plugin intercepts artifact-related calls and executes HTTP `PUT`, `GET`, and `DELETE` requests against a configured Gitea instance.

## Core Extension Points

Jenkins provides an abstract storage API that this plugin implements through three primary classes:

### 1. `GiteaArtifactManagerFactory`
* **Base Class**: `jenkins.model.ArtifactManagerFactory`
* **Role**: Acts as the global configuration layer and factory pattern for the plugin.
* **Responsibilities**:
  * Exposes fields for the Jenkins global configuration UI (`serverUrl`, `owner`, `credentialsId`) using Jelly (`config.jelly`).
  * Instantiates a new `GiteaArtifactManager` for every build execution, passing down the necessary authentication and routing configuration.

### 2. `GiteaArtifactManager`
* **Base Class**: `jenkins.model.ArtifactManager`
* **Role**: The operational engine bound to a specific Jenkins `Run` (build).
* **Responsibilities**:
  * **Archive**: Intercepts the `archiveArtifacts` pipeline step. It iterates through the matched local workspace files and executes an HTTP `PUT` request to upload them directly to Gitea.
  * **Delete**: Intercepts the build deletion event (e.g., log rotation) and executes an HTTP `DELETE` to clean up the corresponding package version in Gitea, preventing orphaned artifacts.
  * **Root**: Initializes and returns the root `GiteaVirtualFile` so Jenkins knows where to start browsing artifacts.

### 3. `GiteaVirtualFile`
* **Base Class**: `jenkins.util.VirtualFile`
* **Role**: A virtualized file system representation required by the Jenkins UI and `unstash` pipeline steps.
* **Responsibilities**:
  * Represents remote artifacts as a tree of directories and files without downloading them locally until requested.
  * Translates Jenkins file-reading methods (`open()`, `length()`, `exists()`) into appropriate Gitea REST API calls.

## Data Flow & API Mapping

The plugin standardizes how Jenkins build properties map to Gitea's Generic Package schema:

| Gitea Concept | Jenkins Equivalent | Source |
| :--- | :--- | :--- |
| `{owner}` | Gitea Organization or User | Configured globally in `GiteaArtifactManagerFactory` |
| `{package_name}` | Jenkins Job / Pipeline Name | Extracted via `build.getParent().getName()` |
| `{package_version}` | Jenkins Build Number | Extracted via `build.getNumber()` |
| `{filename}` | Artifact relative path | Passed dynamically during the `archive` step |

### Example Workflow: Archiving
1. Pipeline executes: `archiveArtifacts artifacts: 'target/*.jar'`
2. Jenkins invokes `GiteaArtifactManager.archive(...)`.
3. The plugin resolves the Gitea API Token using the configured `credentialsId`.
4. For `target/app.jar` in Build #42 of job `my-backend-service`, the plugin streams the file via `PUT`:
   `https://gitea.example.com/api/packages/my-org/generic/my-backend-service/42/target/app.jar`z
