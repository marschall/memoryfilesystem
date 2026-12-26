package com.github.marschall.memoryfilesystem;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.channels.NonWritableChannelException;
import java.nio.channels.WritableByteChannel;
import java.nio.channels.spi.AbstractInterruptibleChannel;
import java.nio.file.FileSystem;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

class FileChannelTest {

  @RegisterExtension
  final FileSystemExtension extension = new FileSystemExtension();

  @Test
  void transferToStopsWhenTargetCannotAcceptMoreBytes() throws IOException {
    Path file = this.extension.getFileSystem().getPath("source");
    Files.write(file, new byte[] {1, 2, 3, 4});

    class PartialTarget extends AbstractInterruptibleChannel implements WritableByteChannel {

      int calls;

      @Override
      public int write(ByteBuffer src) {
        switch (++this.calls) {
          case 1:
            assertEquals(1, src.get());
            assertEquals(2, src.get());
            return 2;
          case 2:
            return 0;
          default:
            throw new AssertionError("unexpected retry after a zero-byte write");
        }
      }

      @Override
      protected void implCloseChannel() {
        // nothing to close
      }
    }

    try (FileChannel source = FileChannel.open(file);
            PartialTarget target = new PartialTarget()) {
      assertEquals(2L, source.transferTo(0L, 4L, target), "write count");
      assertEquals(2, target.calls, "call count");
      assertEquals(0L, source.position(), "source position");
    }
  }

  @Test
  void channelOnDirectoryReading() throws IOException {
    FileSystem fileSystem = this.extension.getFileSystem();

    Path child1 = fileSystem.getPath("child1");
    Files.createFile(child1);

    FileChannel channel = FileChannel.open(child1, StandardOpenOption.READ);
    try {
      channel.force(true);
      assertTrue(channel.isOpen());
      assertEquals(0L, channel.position());
      assertEquals(0L, channel.size());
      channel.position(1L);
      assertEquals(1L, channel.position());
      assertThrows(NonWritableChannelException.class, () -> channel.lock());
    } finally {
      channel.close();
    }
    assertFalse(channel.isOpen());
  }

}
