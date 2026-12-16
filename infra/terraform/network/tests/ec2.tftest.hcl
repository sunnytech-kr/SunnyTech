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
