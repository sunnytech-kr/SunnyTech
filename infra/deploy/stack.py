"""Generate a CloudFormation template from the reviewed SSM script."""
import base64
import json
from pathlib import Path

issuer = "token.actions.githubusercontent.com"
resources = {}
outputs = {}
sub = lambda s: {"Fn::Sub": s}
ref = lambda s: {"Ref": s}
doc = lambda statements: {"Version": "2012-10-17", "Statement": statements}
allow = lambda action, resource: dict(Effect="Allow", Action=action, Resource=resource)
param = sub("arn:aws:ssm:ap-southeast-2:${AWS::AccountId}:parameter/sunnytech/release/ghcr")
provider = sub("arn:aws:iam::${AWS::AccountId}:oidc-provider/" + issuer)
resources["Provider"] = dict(Type="AWS::IAM::OIDCProvider", Condition="CreateProvider",
    Properties=dict(Url="https://" + issuer, ClientIdList=["sts.amazonaws.com"]))
resources["ReadToken"] = dict(Type="AWS::IAM::Policy", Properties=dict(
    Roles=[ref("AppRole"), ref("AiRole")], PolicyName="SunnyTechReleaseRead",
    PolicyDocument=doc([allow("ssm:GetParameter", param)])))
script = base64.b64encode(Path(__file__).with_name("host.sh").read_bytes()).decode()
permissions = [
    allow(["ssm:PutParameter", "ssm:DeleteParameter"], param),
    allow(["ssm:GetCommandInvocation", "ec2:DescribeInstances"], "*"),
    allow("cloudformation:DescribeStacks", ref("AWS::StackId")),
]
for host in ("App", "Ai"):
    name = "SunnyTech-Deploy" + host
    instance = host + "Instance"
    command = ("echo " + script + " | base64 -d | /bin/bash -s -- " + host.lower()
               + " '{{ Digest }}' '{{ Batch }}' '{{ Actor }}'")
    digest = dict(type="String", allowedPattern="^sha256:[a-f0-9]{64}$")
    content = dict(schemaVersion="2.2", description="Deploy " + host,
        parameters=dict(Digest=digest, Batch=digest,
                        Actor=dict(type="String", allowedPattern="^[a-zA-Z0-9_-]{1,100}$")),
        mainSteps=[dict(action="aws:runShellScript", name="deploy",
                        inputs=dict(timeoutSeconds="1200", runCommand=[command]))])
    resources[host + "Document"] = dict(Type="AWS::SSM::Document", Properties=dict(
        Name=name, Content=content, DocumentType="Command", UpdateMethod="NewVersion"))
    outputs[instance] = dict(Value=ref(instance))
    permissions.append(allow("ssm:SendCommand", [
        sub("arn:aws:ssm:ap-southeast-2:${AWS::AccountId}:document/" + name),
        sub("arn:aws:ec2:ap-southeast-2:${AWS::AccountId}:instance/${" + instance + "}")]))
trust = dict(Effect="Allow", Principal=dict(Federated={"Fn::If": [
    "CreateProvider", ref("Provider"), provider]}), Action="sts:AssumeRoleWithWebIdentity",
    Condition=dict(StringEquals={issuer + ":aud": "sts.amazonaws.com",
        issuer + ":sub": ["repo:sunnytech-kr/SunnyTech:ref:refs/heads/main",
            "repo:sunnytech-kr@365571262/SunnyTech@1477500818:ref:refs/heads/main"]}))
resources["ReleaseRole"] = dict(Type="AWS::IAM::Role", Properties=dict(
    RoleName="SunnyTechRelease", AssumeRolePolicyDocument=doc([trust]),
    Policies=[dict(PolicyName="Deploy", PolicyDocument=doc(permissions))]))
outputs["RoleArn"] = dict(Value={"Fn::GetAtt": ["ReleaseRole", "Arn"]})
parameters = {"ExistingProvider": dict(Type="String", AllowedValues=["yes", "no"])}
for host in ("App", "Ai"):
    parameters[host+"Role"] = dict(Type="String")
    parameters[host+"Instance"] = dict(Type="AWS::EC2::Instance::Id")
print(json.dumps(dict(Parameters=parameters, Resources=resources, Outputs=outputs,
    Conditions={"CreateProvider": {"Fn::Equals": [ref("ExistingProvider"), "no"]}})))
