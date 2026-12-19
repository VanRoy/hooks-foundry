# AWS Emulator (https://docs.aws.amazon.com/emulator/): AWS publishes no prebuilt image, only an RPM.
# Used by the integration tests of the SQS connector (see compose.yaml).
FROM public.ecr.aws/amazonlinux/amazonlinux:2023-minimal

# Set by BuildKit / docker compose: amd64 or arm64
ARG TARGETARCH
RUN case "${TARGETARCH:-amd64}" in \
        arm64) ARCH=aarch64 ;; \
        *) ARCH=x86_64 ;; \
    esac \
    && curl -fsSL -o /tmp/aws-emulator.rpm \
        "https://downloads.aws.com/aws-emulator/packages/aws-emulator/LTS/latest/aws-emulator-${ARCH}.rpm" \
    && rpm -i /tmp/aws-emulator.rpm && rm /tmp/aws-emulator.rpm \
    && mkdir -p /home/emulator && chown 1000 /home/emulator

USER 1000
ENV HOME=/home/emulator EMULATOR_BIND_ADDRESS=0.0.0.0
ENTRYPOINT ["aws-emulator"]
