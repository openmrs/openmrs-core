pipeline {
    agent any

    stages {
        stage('Verify Git') {
            steps {
                sh 'git --version'
            }
        }

        stage('Check Source Code') {
            steps {
                sh 'pwd'
                sh 'ls -la'
            }
        }

        stage('Build') {
            steps {
                echo 'Build stage started'
            }
        }
    }
}
