# Gitea Artifact Manager Plugin for Jenkins

A Jenkins plugin that uses the [Gitea Generic Package Registry](https://docs.gitea.com/usage/packages/generic) as a backend for storing build artifacts and stashes, replacing the default local file-system storage.

## License

This project is licensed under the Apache License, Version 2.0 — see [LICENSE](LICENSE).

Copyright 2026 [Amarula Solutions](https://www.amarulasolutions.com)

## Requirements

- Java 17+
- Maven 3.8+
- Jenkins 2.479.3 or later
- A Gitea instance with Generic Package support

## Build

```bash
# Compile and package the plugin
mvn clean package

# The .hpi file will be in target/gitea-artifactory.hpi
```

## Run Locally

```bash
# Start a local Jenkins instance with the plugin pre-installed
mvn hpi:run
```

Jenkins will be available at `http://localhost:8080/unsecured`

## Install on a Jenkins Server

1. Build the plugin: `mvn clean package`
2. Upload `target/gitea-artifactory.hpi` via **Manage Jenkins → Manage Plugins → Advanced → Upload Plugin**
3. Restart Jenkins

## Configuration

### Global Configuration

Navigate to **Manage Jenkins → Configure System → Artifact Management for Builds**:

1. Select **Gitea Artifact Manager** from the dropdown
2. Configure:
   - **Gitea Server URL**: The base URL of your Gitea instance (e.g., `https://gitea.example.com`)
   - **Owner**: The Gitea user or organization that will own the package
   - **API Token**: A Jenkins credential containing a Gitea personal access token with package read/write permissions

### Gitea API Token Permissions

The token needs at minimum:
- `read:package`
- `write:package`

## How It Works

The plugin maps Jenkins build information to Gitea's Generic Package API:

| Gitea Concept      | Jenkins Equivalent              |
|--------------------|---------------------------------|
| `{owner}`          | Global configuration            |
| `{package_name}`   | Jenkins Job / Pipeline name     |
| `{package_version}`| Jenkins Build number            |
| `{filename}`       | Artifact relative path          |

### API Mapping

- **Upload**: `PUT /api/packages/{owner}/generic/{package_name}/{package_version}/{filename}`
- **Download**: `GET /api/packages/{owner}/generic/{package_name}/{package_version}/{filename}`
- **Delete**: `DELETE /api/packages/{owner}/generic/{package_name}/{package_version}`

## Usage in Pipelines

Once the plugin is configured globally, use standard Jenkins pipeline steps:

```groovy
pipeline {
    agent any
    stages {
        stage('Build') {
            steps {
                sh 'make'
                archiveArtifacts artifacts: 'target/*.jar'
            }
        }
    }
}
```

The `archiveArtifacts` step will automatically upload matched files to your configured Gitea instance instead of storing them locally.
