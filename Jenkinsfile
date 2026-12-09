pipeline {
    agent any

    tools {
        jdk 'JDK17'
        maven 'Maven3'
    }

    options {
        timestamps()
        disableConcurrentBuilds()
        buildDiscarder(logRotator(numToKeepStr: '20'))
    }

    parameters {
        booleanParam(name: 'SKIP_TESTS', defaultValue: true, description: 'Skip tests during CI build.')
        booleanParam(name: 'DEPLOY_TO_NEXUS', defaultValue: false, description: 'Deploy Maven artifact to Nexus.')
        booleanParam(name: 'DEPLOY_DOCKER', defaultValue: true, description: 'Build Docker image and restart the app container.')
        string(name: 'DOCKER_IMAGE_NAME', defaultValue: 'lingolens', description: 'Docker image name used on the Jenkins agent.')
        string(name: 'DOCKER_HOST_PORT', defaultValue: '18080', description: 'Host port mapped to container port 8080.')
        string(name: 'INFRASTRUCTURE_HOST', defaultValue: 'host.docker.internal', description: 'Host reached by the app container for PostgreSQL, Redis, and MinIO.')
        string(name: 'MINIO_PUBLIC_URL_PREFIX', defaultValue: 'http://hitsuzi.japaneast.cloudapp.azure.com:9000/lingolens', description: 'Public URL prefix returned for uploaded objects.')
        string(name: 'TTS_PUBLIC_BASE_URL', defaultValue: 'http://hitsuzi.japaneast.cloudapp.azure.com:18080', description: 'Public backend URL used by signed TTS audio links.')
        string(name: 'LLM_GROUNDING_INVOKE_URL', defaultValue: 'https://generativelanguage.googleapis.com/v1beta', description: 'Gemini Developer API base URL.')
        string(name: 'LLM_ENRICHMENT_INVOKE_URL', defaultValue: 'https://api.openai.com/v1/chat/completions', description: 'GPT-6 Luna Chat Completions endpoint.')
    }

    environment {
        MAVEN_REPO_LOCAL = '.m2/repository'
        NEXUS_CREDENTIALS_ID = 'nexus-admin'
        GEMINI_API_KEY_CREDENTIALS_ID = 'lingolens-gemini-api-key'
        OPENAI_LLM_AUTHORIZATION_CREDENTIALS_ID = 'lingolens-openai-llm-authorization'
        GOOGLE_TTS_SERVICE_ACCOUNT_CREDENTIALS_ID = 'lingolens-google-tts-service-account-json'
        DB_CREDENTIALS_ID = 'lingolens-db'
        REDIS_PASSWORD_CREDENTIALS_ID = 'lingolens-redis-password'
        MINIO_CREDENTIALS_ID = 'lingolens-minio'
        JWT_SECRET_CREDENTIALS_ID = 'lingolens-jwt-secret'
        APP_CONTAINER_NAME = 'lingolens-app'
        APP_CONTAINER_PORT = '8080'
    }

    stages {
        stage('Checkout Code') {
            steps {
                echo 'Checking out LingoLens source code...'
                checkout([$class: 'GitSCM',
                    branches: [[name: '*/main']],
                    extensions: [],
                    userRemoteConfigs: [[
                        credentialsId: 'git-ssh-auth',
                        url: 'git@github.com:hatsune-hitsuzi/LingoLens.git'
                    ]]
                ])
            }
        }

        stage('Maven Build') {
            steps {
                echo 'Building with JDK17 and Maven3...'
                script {
                    mvn("clean package ${testFlag()}")
                }
            }
        }

        stage('Archive Artifact') {
            steps {
                echo 'Archiving build artifacts...'
                archiveArtifacts artifacts: 'target/*.jar', fingerprint: true
            }
        }

        stage('Deploy to Nexus') {
            when {
                expression { return params.DEPLOY_TO_NEXUS }
            }
            steps {
                echo 'Deploying Maven artifact to Nexus...'
                withCredentials([usernamePassword(
                        credentialsId: env.NEXUS_CREDENTIALS_ID,
                        usernameVariable: 'NEXUS_USERNAME',
                        passwordVariable: 'NEXUS_PASSWORD'
                )]) {
                    script {
                        writeMavenSettings()
                        mvn("deploy ${testFlag()} -Dspring-boot.repackage.skip=true -s settings-ci.xml")
                    }
                }
            }
            post {
                always {
                    script {
                        removeFile('settings-ci.xml')
                    }
                }
            }
        }

        stage('Docker Build') {
            when {
                expression { return params.DEPLOY_DOCKER }
            }
            steps {
                echo 'Building Docker image...'
                script {
                    dockerBuild()
                }
            }
        }

        stage('Docker Deploy') {
            when {
                expression { return params.DEPLOY_DOCKER }
            }
            steps {
                echo 'Deploying Docker container...'
                script {
                    dockerDeploy()
                }
            }
        }
    }

    post {
        success {
            echo 'LingoLens pipeline finished successfully.'
        }
        failure {
            echo 'LingoLens pipeline failed. Check the stage logs above.'
        }
    }
}

String testFlag() {
    return params.SKIP_TESTS ? '-DskipTests' : ''
}

void mvn(String goals) {
    String command = "mvn -B -U -Dmaven.repo.local=${env.MAVEN_REPO_LOCAL} ${goals}".trim()
    if (isUnix()) {
        sh command
    } else {
        bat command
    }
}

void writeMavenSettings() {
    writeFile file: 'settings-ci.xml', text: """<settings xmlns="http://maven.apache.org/SETTINGS/1.0.0"
          xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance"
          xsi:schemaLocation="http://maven.apache.org/SETTINGS/1.0.0 https://maven.apache.org/xsd/settings-1.0.0.xsd">
    <servers>
        <server>
            <id>nexus-releases</id>
            <username>${env.NEXUS_USERNAME}</username>
            <password>${env.NEXUS_PASSWORD}</password>
        </server>
        <server>
            <id>nexus-snapshots</id>
            <username>${env.NEXUS_USERNAME}</username>
            <password>${env.NEXUS_PASSWORD}</password>
        </server>
    </servers>
</settings>
"""
}

void removeFile(String path) {
    if (isUnix()) {
        sh "rm -f ${path}"
    } else {
        bat "if exist ${path} del /f /q ${path}"
    }
}

String dockerImageTag() {
    return "${dockerImageName()}:${env.BUILD_NUMBER}"
}

String dockerImageName() {
    return params.DOCKER_IMAGE_NAME.trim().toLowerCase()
}

String dockerHostPort() {
    return params.DOCKER_HOST_PORT.trim()
}

void validateDockerConfig() {
    String imageName = dockerImageName()
    String hostPort = dockerHostPort()
    if (!(imageName ==~ /^[a-z0-9][a-z0-9._\/-]{0,127}$/)) {
        error("Invalid DOCKER_IMAGE_NAME: ${imageName}")
    }
    if (!(hostPort ==~ /^[0-9]{1,5}$/)) {
        error("Invalid DOCKER_HOST_PORT: ${hostPort}")
    }
    Integer port = hostPort as Integer
    if (port < 1 || port > 65535) {
        error("DOCKER_HOST_PORT is out of range: ${hostPort}")
    }
    validateHttpUrl('LLM_GROUNDING_INVOKE_URL', params.LLM_GROUNDING_INVOKE_URL)
    validateHttpUrl('LLM_ENRICHMENT_INVOKE_URL', params.LLM_ENRICHMENT_INVOKE_URL)
    validateHttpUrl('MINIO_PUBLIC_URL_PREFIX', params.MINIO_PUBLIC_URL_PREFIX)
    validateHttpUrl('TTS_PUBLIC_BASE_URL', params.TTS_PUBLIC_BASE_URL)
}

void validateHttpUrl(String name, String value) {
    String normalized = value == null ? '' : value.trim()
    if (!(normalized ==~ /^https?:\/\/[^\s]+$/)) {
        error("${name} must be a non-empty HTTP(S) URL: ${normalized}")
    }
}

void dockerBuild() {
    if (!isUnix()) {
        error('Docker deploy requires a Linux Jenkins agent.')
    }
    validateDockerConfig()
    String image = dockerImageTag()
    String imageName = dockerImageName()
    sh """
        docker build --pull -t ${image} -t ${imageName}:latest .
    """
}

void dockerDeploy() {
    if (!isUnix()) {
        error('Docker deploy requires a Linux Jenkins agent.')
    }
    validateDockerConfig()
    String image = dockerImageTag()
    String hostPort = dockerHostPort()
    withEnv([
            "INFRASTRUCTURE_HOST=${params.INFRASTRUCTURE_HOST.trim()}",
            "MINIO_PUBLIC_URL_PREFIX=${params.MINIO_PUBLIC_URL_PREFIX.trim()}",
            "TTS_PUBLIC_BASE_URL=${params.TTS_PUBLIC_BASE_URL.trim()}",
            "LLM_GROUNDING_INVOKE_URL=${params.LLM_GROUNDING_INVOKE_URL.trim()}",
            "LLM_ENRICHMENT_INVOKE_URL=${params.LLM_ENRICHMENT_INVOKE_URL.trim()}"
    ]) {
        withCredentials([
                string(credentialsId: env.GEMINI_API_KEY_CREDENTIALS_ID, variable: 'GEMINI_API_KEY'),
                string(credentialsId: env.OPENAI_LLM_AUTHORIZATION_CREDENTIALS_ID, variable: 'OPENAI_LLM_AUTHORIZATION'),
                string(credentialsId: env.GOOGLE_TTS_SERVICE_ACCOUNT_CREDENTIALS_ID, variable: 'GOOGLE_TTS_SERVICE_ACCOUNT_JSON'),
                usernamePassword(credentialsId: env.DB_CREDENTIALS_ID, usernameVariable: 'DB_USERNAME', passwordVariable: 'DB_PASSWORD'),
                string(credentialsId: env.REDIS_PASSWORD_CREDENTIALS_ID, variable: 'REDIS_PASSWORD'),
                usernamePassword(credentialsId: env.MINIO_CREDENTIALS_ID, usernameVariable: 'MINIO_ACCESS_KEY', passwordVariable: 'MINIO_SECRET_KEY'),
                string(credentialsId: env.JWT_SECRET_CREDENTIALS_ID, variable: 'JWT_SECRET')
        ]) {
            sh """
            set +x
            GOOGLE_TTS_CREDENTIALS_BASE64=\$(printf '%s' "\$GOOGLE_TTS_SERVICE_ACCOUNT_JSON" | base64 -w 0)
            TTS_SIGNING_SECRET=\$(printf '%s' "\$GOOGLE_TTS_SERVICE_ACCOUNT_JSON" | sha256sum | awk '{print \$1}')
            docker stop ${env.APP_CONTAINER_NAME} >/dev/null 2>&1 || true
            docker rm ${env.APP_CONTAINER_NAME} >/dev/null 2>&1 || true
            docker run -d \\
                --name ${env.APP_CONTAINER_NAME} \\
                --restart unless-stopped \\
                --add-host=host.docker.internal:host-gateway \\
                -p ${hostPort}:${env.APP_CONTAINER_PORT} \\
                -e TZ=Asia/Shanghai \\
                -e LINGOLENS_DB_URL="jdbc:postgresql://\$INFRASTRUCTURE_HOST:5432/lingolens" \\
                -e LINGOLENS_DB_USERNAME="\$DB_USERNAME" \\
                -e LINGOLENS_DB_PASSWORD="\$DB_PASSWORD" \\
                -e LINGOLENS_REDIS_HOST="\$INFRASTRUCTURE_HOST" \\
                -e LINGOLENS_REDIS_PASSWORD="\$REDIS_PASSWORD" \\
                -e LINGOLENS_MINIO_ENDPOINT="http://\$INFRASTRUCTURE_HOST:9000" \\
                -e LINGOLENS_MINIO_ACCESS_KEY="\$MINIO_ACCESS_KEY" \\
                -e LINGOLENS_MINIO_SECRET_KEY="\$MINIO_SECRET_KEY" \\
                -e LINGOLENS_JWT_SECRET="\$JWT_SECRET" \\
                -e LINGOLENS_MINIO_PUBLIC_URL_PREFIX="\$MINIO_PUBLIC_URL_PREFIX" \\
                -e LINGOLENS_TTS_ENABLED=true \\
                -e LINGOLENS_TTS_PUBLIC_BASE_URL="\$TTS_PUBLIC_BASE_URL" \\
                -e LINGOLENS_TTS_CREDENTIALS_BASE64="\$GOOGLE_TTS_CREDENTIALS_BASE64" \\
                -e LINGOLENS_TTS_SIGNING_SECRET="\$TTS_SIGNING_SECRET" \\
                -e LINGOLENS_LLM_ENABLED=true \\
                -e LINGOLENS_LLM_GROUNDING_INVOKE_URL="\$LLM_GROUNDING_INVOKE_URL" \\
                -e LINGOLENS_LLM_GROUNDING_API_KEY="\$GEMINI_API_KEY" \\
                -e LINGOLENS_LLM_GROUNDING_PROVIDER=gemini \\
                -e LINGOLENS_LLM_GROUNDING_MODEL=gemini-3.5-flash-lite \\
                -e LINGOLENS_LLM_GROUNDING_FALLBACK_MODEL=gemini-flash-lite-latest \\
                -e LINGOLENS_LLM_GROUNDING_MAX_TOKENS=600 \\
                -e LINGOLENS_LLM_GROUNDING_TEMPERATURE=0.1 \\
                -e LINGOLENS_LLM_ENRICHMENT_INVOKE_URL="\$LLM_ENRICHMENT_INVOKE_URL" \\
                -e LINGOLENS_LLM_ENRICHMENT_AUTHORIZATION="\$OPENAI_LLM_AUTHORIZATION" \\
                -e LINGOLENS_LLM_ENRICHMENT_MODEL=gpt-6-luna \\
                -e LINGOLENS_LLM_ENRICHMENT_MAX_TOKENS=2400 \\
                -e LINGOLENS_LLM_ENRICHMENT_TEMPERATURE=0.1 \\
                -e LINGOLENS_LLM_REQUEST_TIMEOUT_SECONDS=90 \\
                -e LINGOLENS_LLM_STREAM_TIMEOUT_SECONDS=90 \\
                ${image}
            docker ps --filter "name=${env.APP_CONTAINER_NAME}"
            """
        }
    }
}
