# Gitea Artifact Manager Plugin for Jenkins

## Project Overview
This project is a Jenkins plugin that allows Jenkins to use the Gitea Generic Package Registry as its backend storage for build artifacts and stashes. It replaces Jenkins' default local file system artifact storage by implementing the Jenkins `ArtifactManager` API.

## Tech Stack
* **Language**: Java 17
* **Build Tool**: Apache Maven
* **Framework**: Jenkins Plugin API (HPI)
* **HTTP Client**: OkHttp (for Gitea API communication)

## Important Maven Commands
* **Build the plugin**: `mvn clean install`
* **Run a local Jenkins test instance**: `mvn hpi:run` (Starts Jenkins on `http://localhost:8080` with the plugin pre-installed)
* **Format code / Checkstyle**: `mvn spotbugs:check` (Standard Jenkins quality checks)

## Development Guidelines
1. **Jenkins Extension Points**: All core integrations with Jenkins must be annotated with `@Extension`. 
2. **Credentials Handling**: Never hardcode or store Gitea API tokens in plain text. Always use the Jenkins Credentials API to resolve the `credentialsId` provided in the global configuration.
3. **Virtual File System**: Jenkins requires artifacts to be mapped to a virtual file system. Interactions with Gitea's API (downloads, directory listings) must be implemented inside the `GiteaVirtualFile` class extending `jenkins.util.VirtualFile`.
4. **API Mapping**:
   * Gitea Endpoint: `PUT /api/packages/{owner}/generic/{package_name}/{package_version}/{filename}`
   * Jenkins Mapping: `{owner}` (Global Config), `{package_name}` (Job Name), `{package_version}` (Build Number).

## File Structure Highlights
* `src/main/java/.../GiteaArtifactManagerFactory.java`: Entry point and UI configuration.
* `src/main/java/.../GiteaArtifactManager.java`: Core upload/delete lifecycle logic.
* `src/main/java/.../GiteaVirtualFile.java`: Read/download logic from Gitea.
* `src/main/resources/.../config.jelly`: Jelly UI for Jenkins configuration.
* `pom.xml`: Dependency management and Jenkins baseline versioning.
