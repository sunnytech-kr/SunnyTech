locals {
  servers = { app = aws_subnet.app.id, ai = aws_subnet.ai.id }
}

resource "aws_iam_role" "server" {
  for_each = local.servers
  name     = "sunnytech-${each.key}-ec2"
  assume_role_policy = jsonencode({
    Version = "2012-10-17"
    Statement = [{
      Effect    = "Allow"
      Principal = { Service = "ec2.amazonaws.com" }
      Action    = "sts:AssumeRole"
    }]
  })
}

resource "aws_iam_role_policy_attachment" "ssm" {
  for_each   = local.servers
  role       = aws_iam_role.server[each.key].name
  policy_arn = "arn:aws:iam::aws:policy/AmazonSSMManagedInstanceCore"
}

resource "aws_iam_instance_profile" "server" {
  for_each = local.servers
  name     = "sunnytech-${each.key}-ec2"
  role     = aws_iam_role.server[each.key].name
}

resource "aws_instance" "server" {
  for_each                    = local.servers
  ami                         = "ami-0a738b78948e7599e"
  instance_type               = "t4g.micro"
  subnet_id                   = each.value
  vpc_security_group_ids      = [aws_security_group.server[each.key].id]
  associate_public_ip_address = true
  iam_instance_profile        = aws_iam_instance_profile.server[each.key].name
  user_data                   = file("${path.module}/bootstrap.sh")
  user_data_replace_on_change = true
  tags                        = { Name = "sunnytech-${each.key}" }

  metadata_options {
    http_tokens                 = "required"
    http_put_response_hop_limit = each.key == "app" && var.photo_imds_guard_verified ? 2 : 1
  }

  credit_specification {
    cpu_credits = "standard"
  }

  root_block_device {
    encrypted             = true
    volume_size           = 20
    volume_type           = "gp3"
    delete_on_termination = true
  }

  depends_on = [aws_iam_role_policy_attachment.ssm, aws_route.internet, aws_route_table_association.public, aws_vpc_security_group_egress_rule.https]
}
