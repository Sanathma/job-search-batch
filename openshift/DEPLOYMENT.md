# OpenShift Deployment Guide

This guide explains how to deploy the Dallas Lead Software Engineer Job Search application to Red Hat OpenShift.

## Prerequisites

- Access to an OpenShift cluster (v4.x or later)
- `oc` CLI tool installed and configured
- Project/namespace created in OpenShift
- Git repository with the application code
- (Optional) Ollama service deployed for AI summarization

## Architecture Overview

The deployment consists of:
- **Spring Boot Application**: Main job search service
- **PostgreSQL Database**: Persistent data storage
- **ConfigMap**: Configuration values
- **Secret**: Sensitive credentials
- **Service**: Internal cluster access
- **Route**: External HTTPS access

## Deployment Steps

### 1. Login to OpenShift

```bash
oc login <your-openshift-server>
oc project <your-project-name>
```

### 2. Update Configuration Files

#### Update BuildConfig Git Repository

Edit `openshift/buildconfig.yaml` and replace `<your-git-repo-url>` with your actual Git repository URL:

```yaml
source:
  type: Git
  git:
    uri: https://github.com/yourusername/spring-ai-test-gen.git
    ref: main
```

#### Update Secret Passwords

Edit `openshift/secret.yaml` and replace `CHANGE_THIS_PASSWORD` with secure passwords:

```yaml
stringData:
  datasource-username: "job_search"
  datasource-password: "your-secure-password"
  postgres-username: "job_search"
  postgres-password: "your-secure-password"
```

#### Update Deployment Image Reference

Edit `openshift/deployment.yaml` and replace `<project-name>` with your OpenShift project name:

```yaml
image: image-registry.openshift-image-registry.svc:5000/<your-project-name>/dallas-lead-job-search:latest
```

### 3. Apply Configuration

Apply all OpenShift resources in order:

```bash
# Apply ConfigMap and Secret
oc apply -f openshift/configmap.yaml
oc apply -f openshift/secret.yaml

# Apply PostgreSQL resources
oc apply -f openshift/postgres-pvc.yaml
oc apply -f openshift/postgres-deployment.yaml

# Apply BuildConfig and ImageStream
oc apply -f openshift/imagestream.yaml
oc apply -f openshift/buildconfig.yaml

# Apply Application resources
oc apply -f openshift/deployment.yaml
oc apply -f openshift/service.yaml
oc apply -f openshift/route.yaml
```

### 4. Build the Application

Trigger the build using the BuildConfig:

```bash
oc start-build dallas-lead-job-search
```

Monitor the build:

```bash
oc logs -f bc/dallas-lead-job-search
```

### 5. Verify Deployment

Check pod status:

```bash
oc get pods
```

Expected output should show both `postgres` and `dallas-lead-job-search` pods running.

Check application logs:

```bash
oc logs -f deployment/dallas-lead-job-search
```

### 6. Access the Application

Get the route URL:

```bash
oc get route dallas-lead-job-search
```

Access the application at the displayed URL (e.g., `https://dallas-lead-job-search-<project>.<domain>`)

## Ollama Integration

The application requires Ollama for AI summarization. You have two options:

### Option 1: External Ollama Service

If you have Ollama running externally, update the ConfigMap:

```bash
oc edit configmap job-search-config
```

Set `ollama-base-url` to your external Ollama service URL.

### Option 2: Deploy Ollama in OpenShift

Create an Ollama deployment in OpenShift:

```yaml
apiVersion: apps/v1
kind: Deployment
metadata:
  name: ollama
spec:
  replicas: 1
  selector:
    matchLabels:
      app: ollama
  template:
    metadata:
      labels:
        app: ollama
    spec:
      containers:
        - name: ollama
          image: ollama/ollama:latest
          ports:
            - containerPort: 11434
          resources:
            limits:
              memory: "2Gi"
              cpu: "2000m"
            requests:
              memory: "1Gi"
              cpu: "1000m"
          volumeMounts:
            - name: ollama-storage
              mountPath: /root/.ollama
      volumes:
        - name: ollama-storage
          persistentVolumeClaim:
            claimName: ollama-pvc
---
apiVersion: v1
kind: Service
metadata:
  name: ollama-service
spec:
  ports:
    - port: 11434
      targetPort: 11434
  selector:
    app: ollama
---
apiVersion: v1
kind: PersistentVolumeClaim
metadata:
  name: ollama-pvc
spec:
  accessModes:
    - ReadWriteOnce
  resources:
    requests:
      storage: 10Gi
```

Apply and pull the model:

```bash
oc apply -f openshift/ollama.yaml
oc exec -it deployment/ollama -- ollama pull gemma:2b
```

## Scaling

Scale the application:

```bash
oc scale deployment dallas-lead-job-search --replicas=3
```

## Monitoring

View application health:

```bash
oc get endpoints dallas-lead-job-search
oc describe pod <pod-name>
```

View logs:

```bash
oc logs -f deployment/dallas-lead-job-search
```

## Troubleshooting

### Pod Not Starting

```bash
oc describe pod <pod-name>
oc logs <pod-name>
```

### Database Connection Issues

Verify PostgreSQL is running:

```bash
oc get pods -l app=postgres
oc logs deployment/postgres
```

Test database connectivity from the application pod:

```bash
oc rsh deployment/dallas-lead-job-search
nc -zv postgres 5432
```

### Build Failures

Check build logs:

```bash
oc logs -f bc/dallas-lead-job-search
```

### Route Not Accessible

Check route status:

```bash
oc get route dallas-lead-job-search
oc describe route dallas-lead-job-search
```

## Cleanup

To remove all resources:

```bash
oc delete -f openshift/route.yaml
oc delete -f openshift/service.yaml
oc delete -f openshift/deployment.yaml
oc delete -f openshift/buildconfig.yaml
oc delete -f openshift/imagestream.yaml
oc delete -f openshift/postgres-deployment.yaml
oc delete -f openshift/postgres-pvc.yaml
oc delete -f openshift/configmap.yaml
oc delete -f openshift/secret.yaml
```

## Security Notes

- Always use strong passwords in production
- Use OpenShift's built-in security contexts
- Enable network policies if required
- Consider using OpenShift's integrated image registry for security scanning
- Regularly update base images and dependencies

## Local Development

For local development, continue using Docker Compose:

```bash
docker-compose up -d
```

The OpenShift configuration is only for production deployments.
