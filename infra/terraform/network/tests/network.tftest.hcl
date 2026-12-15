mock_provider "aws" {}

variables {
  allowed_account_id = "000000000000"
}

run "network_policy" {
  command = plan
  assert {
    condition = (
      aws_subnet.app.cidr_block == "10.42.1.0/24" &&
      aws_subnet.ai.cidr_block == "10.42.2.0/24" &&
      !aws_subnet.app.map_public_ip_on_launch &&
      !aws_subnet.ai.map_public_ip_on_launch
    )
    error_message = "Use distinct subnets without automatic public IPs."
  }
  assert {
    condition = (
      length(aws_vpc_security_group_ingress_rule.web) == 2 &&
      alltrue([for rule in aws_vpc_security_group_ingress_rule.web :
        contains([80, 443], rule.from_port) && rule.from_port == rule.to_port && rule.ip_protocol == "tcp"
      ]) &&
      aws_vpc_security_group_ingress_rule.ai.from_port == 8000 &&
      aws_vpc_security_group_ingress_rule.ai.to_port == 8000 &&
      aws_vpc_security_group_ingress_rule.ai.cidr_ipv4 == null
    )
    error_message = "Only web ports may be public. AI must use security group references."
  }
}

run "database_isolation" {
  command = plan

  override_resource {
    target          = aws_security_group.server["app"]
    override_during = plan
    values          = { id = "sg-00000000000000001" }
  }
  override_resource {
    target          = aws_security_group.database
    override_during = plan
    values          = { id = "sg-00000000000000002" }
  }
  override_resource {
    target          = aws_route_table.database
    override_during = plan
    values          = { id = "rtb-00000000000000001" }
  }
  assert {
    condition = (
      length(aws_subnet.database) == 2 &&
      aws_subnet.database["primary"].availability_zone == aws_subnet.app.availability_zone &&
      aws_subnet.database["primary"].availability_zone != aws_subnet.database["secondary"].availability_zone &&
      aws_subnet.database["primary"].cidr_block == "10.42.3.0/24" &&
      aws_subnet.database["secondary"].cidr_block == "10.42.4.0/24" &&
      alltrue([for subnet in aws_subnet.database : !subnet.map_public_ip_on_launch]) &&
      length(aws_route_table.database.route) == 0 &&
      length(aws_route_table_association.database) == 2 &&
      alltrue([for link in aws_route_table_association.database : link.route_table_id == aws_route_table.database.id])
    )
    error_message = "DB subnets must span two AZs and use the isolated route table."
  }
  assert {
    condition = (
      aws_vpc_security_group_ingress_rule.mysql.security_group_id == aws_security_group.database.id &&
      aws_vpc_security_group_ingress_rule.mysql.referenced_security_group_id == aws_security_group.server["app"].id &&
      aws_vpc_security_group_egress_rule.mysql.security_group_id == aws_security_group.server["app"].id &&
      aws_vpc_security_group_egress_rule.mysql.referenced_security_group_id == aws_security_group.database.id &&
      alltrue([for rule in [aws_vpc_security_group_ingress_rule.mysql, aws_vpc_security_group_egress_rule.mysql] :
        rule.ip_protocol == "tcp" && rule.from_port == 3306 && rule.to_port == 3306 && rule.cidr_ipv4 == null && rule.cidr_ipv6 == null
      ])
    )
    error_message = "Allow MySQL only from the app security group."
  }
}
