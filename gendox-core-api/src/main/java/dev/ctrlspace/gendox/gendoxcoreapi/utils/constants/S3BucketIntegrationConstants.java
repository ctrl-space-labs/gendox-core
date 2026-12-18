package dev.ctrlspace.gendox.gendoxcoreapi.utils.constants;

public class S3BucketIntegrationConstants {

    public static final String OBJECT_ROOT_EVENT = "/Records/0/eventName";
    public static final String OBJECT_ROOT_BUCKET_NAME = "/Records/0/s3/bucket/name";
    public static final String OBJECT_ROOT_KEY = "/Records/0/s3/object/key";
    // Put, Post, Copy and CompleteMultipartUpload all leave a whole object in the bucket
    public static final String EVENT_OBJECT_CREATED_PREFIX = "ObjectCreated:";
    public static final String EVENT_DELETE_DOCUMENT = "ObjectRemoved:Delete";
}
