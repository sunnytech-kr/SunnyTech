resource "aws_vpc" "main" {
  cidr_block           = "10.42.0.0/16"
  enable_dns_support   = true
  enable_dns_hostnames = true
  tags                 = { Name = "sunnytech" }
}

resource "aws_internet_gateway" "main" {
  vpc_id = aws_vpc.main.id
  tags   = { Name = "sunnytech" }
}

resource "aws_route_table" "public" {
  vpc_id = aws_vpc.main.id
  tags   = { Name = "sunnytech-public" }
}

resource "aws_route" "internet" {
  route_table_id         = aws_route_table.public.id
  destination_cidr_block = "0.0.0.0/0"
  gateway_id             = aws_internet_gateway.main.id
}

resource "aws_subnet" "app" {
  availability_zone       = local.db_zones.primary
  vpc_id                  = aws_vpc.main.id
  cidr_block              = cidrsubnet(aws_vpc.main.cidr_block, 8, 1)
  map_public_ip_on_launch = false
  tags                    = { Name = "sunnytech-app" }
}

resource "aws_subnet" "ai" {
  vpc_id                  = aws_vpc.main.id
  availability_zone       = aws_subnet.app.availability_zone
  cidr_block              = cidrsubnet(aws_vpc.main.cidr_block, 8, 2)
  map_public_ip_on_launch = false
  tags                    = { Name = "sunnytech-ai" }
}

resource "aws_route_table_association" "public" {
  for_each       = { app = aws_subnet.app.id, ai = aws_subnet.ai.id }
  subnet_id      = each.value
  route_table_id = aws_route_table.public.id
}

resource "aws_security_group" "server" {
  for_each    = toset(["app", "ai"])
  name_prefix = "sunnytech-${each.key}-"
  vpc_id      = aws_vpc.main.id
  tags        = { Name = "sunnytech-${each.key}" }
}

resource "aws_vpc_security_group_ingress_rule" "web" {
  for_each          = toset(["80", "443"])
  security_group_id = aws_security_group.server["app"].id
  ip_protocol       = "tcp"
  from_port         = tonumber(each.key)
  to_port           = tonumber(each.key)
  cidr_ipv4         = "0.0.0.0/0"
}

resource "aws_vpc_security_group_ingress_rule" "ai" {
  security_group_id            = aws_security_group.server["ai"].id
  referenced_security_group_id = aws_security_group.server["app"].id
  ip_protocol                  = "tcp"
  from_port                    = 8000
  to_port                      = 8000
}

resource "aws_vpc_security_group_egress_rule" "ai" {
  security_group_id            = aws_security_group.server["app"].id
  referenced_security_group_id = aws_security_group.server["ai"].id
  ip_protocol                  = "tcp"
  from_port                    = 8000
  to_port                      = 8000
}

resource "aws_vpc_security_group_egress_rule" "https" {
  for_each          = aws_security_group.server
  security_group_id = each.value.id
  ip_protocol       = "tcp"
  from_port         = 443
  to_port           = 443
  cidr_ipv4         = "0.0.0.0/0"
}
