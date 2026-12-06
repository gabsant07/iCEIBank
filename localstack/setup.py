"""Idempotent LocalStack bootstrap. Uses actual AWS APIs through awslocal."""
import json
import os
import subprocess

REGION = os.environ.get('AWS_DEFAULT_REGION', 'us-east-1')
ACCOUNT = '000000000000'
PREFIX = 'iceibank'
ROOT = '/serverless'


def aws(*args, optional=False):
    process = subprocess.run(['awslocal', '--region', REGION, *args, '--output', 'json'], capture_output=True, text=True)
    if process.returncode:
        if optional:
            return None
        # Only command/service names are reported; avoid credentials or sensitive payloads.
        raise RuntimeError(f'AWS setup failed: {args[0]} {args[1]}')
    return json.loads(process.stdout) if process.stdout.strip() else {}


def document(value):
    return json.dumps(value, separators=(',', ':'))


def ensure_role(name, statements):
    trust = {'Version': '2012-10-17', 'Statement': [{'Effect': 'Allow', 'Principal': {'Service': 'lambda.amazonaws.com'}, 'Action': 'sts:AssumeRole'}]}
    if aws('iam', 'get-role', '--role-name', name, optional=True) is None:
        aws('iam', 'create-role', '--role-name', name, '--assume-role-policy-document', document(trust))
    aws('iam', 'put-role-policy', '--role-name', name, '--policy-name', name, '--policy-document', document({'Version': '2012-10-17', 'Statement': statements}))
    return f'arn:aws:iam::{ACCOUNT}:role/{name}'


def function(name, role, environment):
    code = f'fileb://{ROOT}/{name}.zip'
    if not os.path.isfile(f'{ROOT}/{name}.zip'):
        raise RuntimeError('Build Lambda artifacts first: cd cloud && npm ci && npm run package')
    previous = aws('lambda', 'get-function', '--function-name', name, optional=True)
    if previous is None:
        aws('lambda', 'create-function', '--function-name', name, '--runtime', 'nodejs22.x', '--handler', 'index.handler',
            '--role', role, '--zip-file', code, '--timeout', '20', '--environment', document({'Variables': environment}))
    else:
        aws('lambda', 'update-function-code', '--function-name', name, '--zip-file', code)
        aws('lambda', 'wait', 'function-updated-v2', '--function-name', name)
        aws('lambda', 'update-function-configuration', '--function-name', name, '--role', role,
            '--environment', document({'Variables': environment}), '--timeout', '20')
    aws('lambda', 'wait', 'function-active-v2', '--function-name', name)
    aws('lambda', 'wait', 'function-updated-v2', '--function-name', name)


def main():
    topic = aws('sns', 'create-topic', '--name', 'iceibank-transacoes')['TopicArn']
    dead_url = aws('sqs', 'create-queue', '--queue-name', 'iceibank-comprovantes-dlq')['QueueUrl']
    dead_arn = aws('sqs', 'get-queue-attributes', '--queue-url', dead_url, '--attribute-names', 'QueueArn')['Attributes']['QueueArn']
    queue_url = aws('sqs', 'create-queue', '--queue-name', 'iceibank-comprovantes')['QueueUrl']
    queue_arn = aws('sqs', 'get-queue-attributes', '--queue-url', queue_url, '--attribute-names', 'QueueArn')['Attributes']['QueueArn']
    policy = {'Version': '2012-10-17', 'Statement': [{'Effect': 'Allow', 'Principal': {'Service': 'sns.amazonaws.com'},
        'Action': 'sqs:SendMessage', 'Resource': queue_arn, 'Condition': {'ArnEquals': {'aws:SourceArn': topic}}}]}
    aws('sqs', 'set-queue-attributes', '--queue-url', queue_url, '--attributes', document({
        'Policy': document(policy), 'VisibilityTimeout': '120',
        'RedrivePolicy': document({'deadLetterTargetArn': dead_arn, 'maxReceiveCount': '5'})}))
    subscriptions = aws('sns', 'list-subscriptions-by-topic', '--topic-arn', topic)['Subscriptions']
    if not any(subscription['Endpoint'] == queue_arn for subscription in subscriptions):
        aws('sns', 'subscribe', '--topic-arn', topic, '--protocol', 'sqs', '--notification-endpoint', queue_arn)

    bucket = 'iceibank-comprovantes'
    if aws('s3api', 'head-bucket', '--bucket', bucket, optional=True) is None:
        aws('s3api', 'create-bucket', '--bucket', bucket)
    table = 'iceibank-comprovantes'
    if aws('dynamodb', 'describe-table', '--table-name', table, optional=True) is None:
        aws('dynamodb', 'create-table', '--table-name', table, '--billing-mode', 'PAY_PER_REQUEST',
            '--attribute-definitions', 'AttributeName=txId,AttributeType=S', '--key-schema', 'AttributeName=txId,KeyType=HASH')
    aws('dynamodb', 'wait', 'table-exists', '--table-name', table)

    resource = f'arn:aws:dynamodb:{REGION}:{ACCOUNT}:table/{table}'
    logs = {'Effect': 'Allow', 'Action': ['logs:CreateLogGroup', 'logs:CreateLogStream', 'logs:PutLogEvents'], 'Resource': f'arn:aws:logs:{REGION}:{ACCOUNT}:*'}
    generate_role = ensure_role('iceibank-gerar-comprovante', [logs,
        {'Effect': 'Allow', 'Action': ['sqs:ReceiveMessage', 'sqs:DeleteMessage', 'sqs:GetQueueAttributes'], 'Resource': queue_arn},
        {'Effect': 'Allow', 'Action': ['s3:PutObject', 's3:GetObject'], 'Resource': f'arn:aws:s3:::{bucket}/comprovantes/*'},
        {'Effect': 'Allow', 'Action': ['dynamodb:GetItem', 'dynamodb:PutItem'], 'Resource': resource}])
    query_role = ensure_role('iceibank-consultar-comprovante', [logs,
        {'Effect': 'Allow', 'Action': 's3:GetObject', 'Resource': f'arn:aws:s3:::{bucket}/comprovantes/*'},
        {'Effect': 'Allow', 'Action': 'dynamodb:GetItem', 'Resource': resource}])
    environment = {'RECEIPTS_BUCKET': bucket, 'RECEIPTS_TABLE': table,
                   'AWS_ENDPOINT_URL': os.environ.get('ICEIBANK_LAMBDA_ENDPOINT', 'http://localstack:4566')}
    function('gerar-comprovante', generate_role, environment)
    function('consultar-comprovante', query_role, environment)
    mappings = aws('lambda', 'list-event-source-mappings', '--function-name', 'gerar-comprovante', '--event-source-arn', queue_arn)['EventSourceMappings']
    if not mappings:
        aws('lambda', 'create-event-source-mapping', '--function-name', 'gerar-comprovante', '--event-source-arn', queue_arn,
            '--batch-size', '10', '--function-response-types', 'ReportBatchItemFailures')

    apis = aws('apigateway', 'get-rest-apis')['items']
    api = next((item for item in apis if item['name'] == 'iceibank-comprovantes'), None)
    if api is None:
        api = aws('apigateway', 'create-rest-api', '--name', 'iceibank-comprovantes')
    api_id = api['id']
    resources = aws('apigateway', 'get-resources', '--rest-api-id', api_id)['items']
    root = next(item for item in resources if item['path'] == '/')
    for part, full in [('comprovantes', '/comprovantes'), ('{txId}', '/comprovantes/{txId}')]:
        existing = next((item for item in resources if item['path'] == full), None)
        if existing is None:
            existing = aws('apigateway', 'create-resource', '--rest-api-id', api_id, '--parent-id', root['id'], '--path-part', part)
        root = existing
    if 'GET' not in root.get('resourceMethods', {}):
        aws('apigateway', 'put-method', '--rest-api-id', api_id, '--resource-id', root['id'], '--http-method', 'GET', '--authorization-type', 'NONE')
    function_arn = f'arn:aws:lambda:{REGION}:{ACCOUNT}:function:consultar-comprovante'
    uri = f'arn:aws:apigateway:{REGION}:lambda:path/2015-03-31/functions/{function_arn}/invocations'
    aws('apigateway', 'put-integration', '--rest-api-id', api_id, '--resource-id', root['id'], '--http-method', 'GET', '--type', 'AWS_PROXY', '--integration-http-method', 'POST', '--uri', uri)
    aws('lambda', 'add-permission', '--function-name', 'consultar-comprovante', '--statement-id', 'apigateway-local',
        '--action', 'lambda:InvokeFunction', '--principal', 'apigateway.amazonaws.com',
        '--source-arn', f'arn:aws:execute-api:{REGION}:{ACCOUNT}:{api_id}/*/GET/comprovantes/*', optional=True)
    aws('apigateway', 'create-deployment', '--rest-api-id', api_id, '--stage-name', 'dev')
    print(f'ICEIBank cloud resources ready. SNS topic: {topic}')
    print(f'Receipt API: http://localhost:4566/restapis/{api_id}/dev/_user_request_/comprovantes/<txId>')


if __name__ == '__main__':
    # The ready hook and an explicit Compose/QA invocation may start together.
    # Serialize bootstrap within the Linux container to avoid create-table races.
    import fcntl
    with open('/tmp/iceibank-bootstrap.lock', 'a') as lock:
        fcntl.flock(lock, fcntl.LOCK_EX)
        main()
