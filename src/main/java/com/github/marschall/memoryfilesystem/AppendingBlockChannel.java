package com.github.marschall.memoryfilesystem;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.ClosedChannelException;
import java.nio.channels.FileChannel;
import java.nio.channels.ReadableByteChannel;
import java.nio.file.AccessDeniedException;
import java.nio.file.FileSystemException;
import java.nio.file.Path;

import com.github.marschall.memoryfilesystem.OneTimePermissionChecker.PermissionChecker;

final class AppendingBlockChannel extends BlockChannel {

  AppendingBlockChannel(MemoryContents memoryContents, boolean deleteOnClose, Path path, PermissionChecker permissionChecker) {
    super(memoryContents, false, deleteOnClose, path, permissionChecker);
    this.position = memoryContents.size();
  }

  @Override
  void writeCheck() throws ClosedChannelException, AccessDeniedException {
    // an appending channel is always writable
    this.closedCheck();
    this.permissionChecker.checkPermission();
  }

  @Override
  public FileChannel position(long newPosition) throws IOException {
    if (newPosition < 0L) {
      throw new IllegalArgumentException("only a non-negative values are allowed, " + newPosition + " is invalid");
    }
    this.closedCheck();
    // ignore setting position in append mode
    return this;
  }

  @Override
  public FileChannel truncate(long size) throws IOException {
    throw new FileSystemException(this.path.toString(), null, "truncation not supported in append mode");
  }

  @Override
  public int write(ByteBuffer src, long position) throws IOException {
    // TODO is this correct?
    throw new FileSystemException(this.path.toString(), null, "writing to a given position is not supported in append mode");
  }

  @Override
  public int write(ByteBuffer src) throws IOException {
    try (AutoRelease lock = this.writeLock()) {
      int written = this.memoryContents.writeAtEnd(src);
      this.position = this.memoryContents.size();
      return written;
    }
  }


  @Override
  public long transferFrom(ReadableByteChannel src, long position, long count) throws IOException {
    // TODO is this correct?
    throw new FileSystemException(this.path.toString(), null, "writing to a given position is not supported in append mode");
  }

  @Override
  public long write(ByteBuffer[] srcs, int offset, int length) throws IOException {
    this.validateOffsetAndLength(srcs, offset, length);
    try (AutoRelease lock = this.writeLock()) {
      // we have to take care this value does not overflow since a single buffer
      // can hold more than Integer.MAX_VALUE bytes and this method returns a long
      long totalWritten = 0L;
      for (int i = 0; i < length; ++i) {
        if (totalWritten == Long.MAX_VALUE) {
          break;
        }

        // we have to make sure a buffers capacity is exhausted before writing into the
        // next buffer so we use the method that returns a long
        long written = this.memoryContents.writeAtEnd(srcs[offset + i], Long.MAX_VALUE - totalWritten);
        if (written != -1) {
          // we could write data, update position and total counter
          this.position += written;
          totalWritten += written;
        } else if (i == 0) {
          // we could not read and it was the first try a reading
          // (i.e. no previous attempt was made)
          return -1L;
        } else {
          // we could not read but previous attempts were successful
          // return result of previous attempts
          break;
        }
      }
      return totalWritten;
    }
  }

  @Override
  public void force(boolean metaData) {
    if (metaData) {
      this.memoryContents.modified();
    }
  }

}
