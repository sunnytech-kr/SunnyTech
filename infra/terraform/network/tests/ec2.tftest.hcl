mock_provider "aws" {}

variables {
  allowed_account_id = "000000000000"
}

run "server_defaults" {
  command = plan

  assert {
    condition = length(aws_instance.server) == 2 && alltrue([
      for server in aws_instance.server :
      server.instance_type == "t4g.micro" &&
      server.metadata_options[0].http_tokens == "required" &&
      server.metadata_options[0].http_put_response_hop_limit == 1 &&
      server.credit_specification[0].cpu_credits == "standard" &&
      server.root_block_device[0].encrypted &&
      server.root_block_device[0].volume_size == 20 &&
      server.root_block_device[0].volume_type == "gp3"
    ])
    error_message = "Check instance count, type, IMDSv2, CPU credits and root volume."
  }
}

run "photo_access_only_for_guarded_app" {
  command = plan

  variables {
    photo_imds_guard_verified = true
  }

  assert {
    condition = (
      aws_instance.server["app"].metadata_options[0].http_tokens == "required" &&
      aws_instance.server["app"].metadata_options[0].http_put_response_hop_limit == 2 &&
      aws_instance.server["ai"].metadata_options[0].http_put_response_hop_limit == 1 &&
      aws_iam_role_policy.plant_photos[0].role == "sunnytech-app-ec2" &&
      jsondecode(aws_iam_role_policy.plant_photos[0].policy).Statement[0].Resource == "arn:aws:s3:::sunnytech-plant-photos-000000000000-ap-southeast-2/plant-photos/*"
    )
    error_message = "Only the guarded app may use the photo prefix via IMDSv2."
  }
}
