@Library('wf-ci') _

wfBuild(
    repo: 'MineAssault',
    upstream: ['WfLib/main', 'WFMedical/neoforge-1.21.1'],
    jdk: '21',
    branches: ['master'],
    build: 'build --no-daemon --stacktrace',
    publish: 'publish --no-daemon --stacktrace -Dorg.gradle.internal.http.socketTimeout=600000 -Dorg.gradle.internal.http.connectionTimeout=600000',
)
