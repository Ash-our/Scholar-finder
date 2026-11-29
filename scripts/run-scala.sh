#!/bin/sh
set -eu
cd /app
exec java -Xms128m -Xmx2g -XX:ActiveProcessorCount=4 @/app/infra/jvm.options -Dfile.encoding=UTF-8 -Duser.timezone=UTC -cp '/app/lib/*' scholarshipmap.Main "$@"
