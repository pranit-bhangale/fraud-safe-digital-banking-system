"""Unit tests for service-manager configuration loading and validation."""

import pytest
from pathlib import Path
from config import build_project_config


def test_build_project_config_default():
    config = build_project_config("service.yaml")
    assert config.project_name == "fraud-safe-digital-banking-system"
    assert len(config.services) == 9
    assert config.delay_between_services == 10

    # Verify exact sequential startup order
    expected_order = [
        "config-server",
        "service-registry",
        "user-service",
        "account-service",
        "fraud-detection",
        "transaction-service",
        "payment-service",
        "notification-service",
        "api-gateway",
    ]
    actual_order = [s.name for s in config.services]
    assert actual_order == expected_order

    # Verify ports
    ports = {s.name: s.port for s in config.services}
    assert ports["config-server"] == 8888
    assert ports["service-registry"] == 8761
    assert ports["user-service"] == 8081
    assert ports["account-service"] == 8082
    assert ports["fraud-detection"] == 8084
    assert ports["transaction-service"] == 8083
    assert ports["payment-service"] == 8085
    assert ports["notification-service"] == 8086
    assert ports["api-gateway"] == 8080
